#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <unistd.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "ggml.h"
#include "ggml-backend.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define LOG_TAG "FoldEdgeLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::once_flag g_backend_init_once;

struct LlamaSessionHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    mtmd_context * mtmd_ctx = nullptr;
    std::atomic<bool> cancel_requested{false};
    std::mutex exec_mutex;

    int32_t n_ctx = 4096;
    int32_t n_batch = 512;
    int32_t n_threads = 6;
    int32_t n_gpu_layers = 0;
    llama_pos n_past = 0;
    std::string kv_quant_name = "Q8_0";

    ~LlamaSessionHandle() {
        if (mtmd_ctx != nullptr) {
            mtmd_free(mtmd_ctx);
            mtmd_ctx = nullptr;
        }
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
    }
};

std::string json_escape(const std::string & input) {
    std::ostringstream out;
    for (unsigned char c : input) {
        switch (c) {
            case '"':  out << "\\\""; break;
            case '\\': out << "\\\\"; break;
            case '\b': out << "\\b";  break;
            case '\f': out << "\\f";  break;
            case '\n': out << "\\n";  break;
            case '\r': out << "\\r";  break;
            case '\t': out << "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out << buf;
                } else {
                    out << static_cast<char>(c);
                }
                break;
        }
    }
    return out.str();
}

std::string jstring_to_utf8(JNIEnv * env, jstring jstr) {
    if (jstr == nullptr) return "";
    const char * chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return "";
    std::string result(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return result;
}

ggml_type parse_kv_type(const std::string & quant) {
    if (quant == "Q4_0" || quant == "q4_0") return GGML_TYPE_Q4_0;
    if (quant == "Q8_0" || quant == "q8_0") return GGML_TYPE_Q8_0;
    return GGML_TYPE_F16;
}

// Checks whether a UTF-8 buffer ends with an incomplete multibyte sequence.
size_t utf8_complete_prefix_len(const std::string & s) {
    if (s.empty()) return 0;
    size_t len = s.size();
    // Walk back up to 3 bytes to inspect the last leading byte.
    size_t back = 0;
    while (back < len && back < 4) {
        unsigned char c = static_cast<unsigned char>(s[len - 1 - back]);
        if ((c & 0xC0) != 0x80) {
            // Leading byte found at index (len - 1 - back)
            size_t expected = 1;
            if ((c & 0x80) == 0x00) expected = 1;
            else if ((c & 0xE0) == 0xC0) expected = 2;
            else if ((c & 0xF0) == 0xE0) expected = 3;
            else if ((c & 0xF8) == 0xF0) expected = 4;
            size_t available = back + 1;
            if (available < expected) {
                return len - available;
            }
            return len;
        }
        ++back;
    }
    return len;
}

std::string format_chat_prompt(
    const llama_model * model,
    const std::vector<std::string> & roles,
    const std::vector<std::string> & contents
) {
    std::vector<llama_chat_message> msgs;
    msgs.reserve(roles.size());
    for (size_t i = 0; i < roles.size(); ++i) {
        msgs.push_back(llama_chat_message{roles[i].c_str(), contents[i].c_str()});
    }

    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr) {
        int32_t needed = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), true, nullptr, 0);
        if (needed > 0) {
            std::string formatted(static_cast<size_t>(needed) + 1, '\0');
            int32_t written = llama_chat_apply_template(
                tmpl, msgs.data(), msgs.size(), true, formatted.data(), static_cast<int32_t>(formatted.size())
            );
            if (written > 0) {
                formatted.resize(static_cast<size_t>(written));
                return formatted;
            }
        }
    }

    // Fallback ChatML template when model metadata has no built-in template
    std::ostringstream oss;
    for (size_t i = 0; i < roles.size(); ++i) {
        oss << "<|im_start|>" << roles[i] << "\n" << contents[i] << "<|im_end|>\n";
    }
    oss << "<|im_start|>assistant\n";
    return oss.str();
}

bool probe_fastrpc_available() {
    if (access("/dev/adsprpc-smd", F_OK) == 0 || access("/dev/adsprpc-smd-secure", F_OK) == 0) {
        return true;
    }
    void * h = dlopen("libcdsprpc.so", RTLD_LAZY | RTLD_LOCAL);
    if (h != nullptr) {
        dlclose(h);
        return true;
    }
    return false;
}

void llama_android_log_callback(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    if (text == nullptr) return;
    int prio = ANDROID_LOG_DEBUG;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_INFO) prio = ANDROID_LOG_INFO;
    __android_log_print(prio, LOG_TAG, "%s", text);
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeInitBackend(JNIEnv *, jobject) {
    std::call_once(g_backend_init_once, []() {
        llama_log_set(llama_android_log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
        LOGI("FoldEdge llama.cpp native backend initialized (devices=%zu)", ggml_backend_dev_count());
    });
}

JNIEXPORT jstring JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeGetBackendInfo(JNIEnv * env, jobject) {
    std::call_once(g_backend_init_once, []() {
        llama_log_set(llama_android_log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
    });

    std::ostringstream json;
    json << "{";
    bool has_vulkan = false;
    json << "\"devices\":[";
    size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        const char * name = ggml_backend_dev_name(dev);
        const char * desc = ggml_backend_dev_description(dev);
        enum ggml_backend_dev_type type = ggml_backend_dev_type(dev);
        size_t free_mem = 0, total_mem = 0;
        ggml_backend_dev_memory(dev, &free_mem, &total_mem);

        const char * type_str = "CPU";
        if (type == GGML_BACKEND_DEVICE_TYPE_GPU) {
            type_str = "GPU";
            has_vulkan = true;
        } else if (type == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            type_str = "IGPU";
            has_vulkan = true;
        } else if (type == GGML_BACKEND_DEVICE_TYPE_ACCEL) {
            type_str = "ACCEL";
        }

        if (i > 0) json << ",";
        json << "{"
             << "\"name\":\"" << json_escape(name ? name : "") << "\","
             << "\"description\":\"" << json_escape(desc ? desc : "") << "\","
             << "\"type\":\"" << type_str << "\","
             << "\"freeMemoryBytes\":" << free_mem << ","
             << "\"totalMemoryBytes\":" << total_mem
             << "}";
    }
    json << "],";
    json << "\"vulkanCompiled\":" <<
#ifdef FOLDEDGE_HAS_VULKAN
        "true"
#else
        "false"
#endif
        << ",";
    json << "\"vulkanDeviceAvailable\":" << (has_vulkan ? "true" : "false") << ",";
    json << "\"hexagonFastRpcPresent\":" << (probe_fastrpc_available() ? "true" : "false") << ",";
    json << "\"systemInfo\":\"" << json_escape(llama_print_system_info()) << "\"";
    json << "}";
    return env->NewStringUTF(json.str().c_str());
}

JNIEXPORT jlong JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeLoadModel(
    JNIEnv * env,
    jobject,
    jstring jModelPath,
    jstring jMmprojPath,
    jint nCtx,
    jint nBatch,
    jint nThreads,
    jint nGpuLayers,
    jstring jKvQuant,
    jboolean useMmap,
    jboolean useFlashAttn,
    jboolean useDirectIo,
    jboolean lazyMode,
    jint moeCacheSizeMb,
    jfloat moeCacheCpuShare
) {
    std::call_once(g_backend_init_once, []() {
        llama_log_set(llama_android_log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
    });

    const std::string model_path = jstring_to_utf8(env, jModelPath);
    const std::string mmproj_path = jstring_to_utf8(env, jMmprojPath);
    const std::string kv_quant = jstring_to_utf8(env, jKvQuant);

    LOGI("Loading GGUF model=%s mmproj=%s nCtx=%d nBatch=%d threads=%d ngl=%d kv=%s mmap=%d dio=%d lazy=%d moeCacheMB=%d cpuShare=%.2f fa=%d",
         model_path.c_str(), mmproj_path.c_str(), nCtx, nBatch, nThreads, nGpuLayers,
         kv_quant.c_str(), useMmap ? 1 : 0, useDirectIo ? 1 : 0, lazyMode ? 1 : 0,
         moeCacheSizeMb, moeCacheCpuShare, useFlashAttn ? 1 : 0);

    auto session = std::make_unique<LlamaSessionHandle>();
    session->n_ctx = nCtx > 0 ? nCtx : 4096;
    session->n_batch = nBatch > 0 ? nBatch : 512;
    session->n_threads = nThreads > 0 ? nThreads : 6;
    session->n_gpu_layers = nGpuLayers;
    session->kv_quant_name = kv_quant.empty() ? "Q8_0" : kv_quant;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = nGpuLayers;
    if (useDirectIo == JNI_TRUE) {
        // Direct I/O avoids Android page-cache bloat & LMKD kills when streaming large MoE / Engram tables from UFS
        mparams.load_mode = LLAMA_LOAD_MODE_DIRECT_IO;
        mparams.lazy_mode = (lazyMode == JNI_TRUE) ? LLAMA_LAZY_MODE_ON : LLAMA_LAZY_MODE_AUTO;
    } else {
        mparams.load_mode = (useMmap == JNI_TRUE) ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;
        mparams.lazy_mode = (lazyMode == JNI_TRUE)
            ? LLAMA_LAZY_MODE_ON
            : ((useMmap == JNI_TRUE) ? LLAMA_LAZY_MODE_AUTO : LLAMA_LAZY_MODE_OFF);
    }

    session->model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (session->model == nullptr) {
        LOGE("Failed to load GGUF model: %s", model_path.c_str());
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(session->n_ctx);
    cparams.n_batch = static_cast<uint32_t>(session->n_batch);
    cparams.n_ubatch = static_cast<uint32_t>(std::min(session->n_batch, 512));
    cparams.n_threads = session->n_threads;
    cparams.n_threads_batch = std::min(session->n_threads + 2, 8);
    cparams.type_k = parse_kv_type(session->kv_quant_name);
    cparams.type_v = parse_kv_type(session->kv_quant_name);
    cparams.flash_attn_type = (useFlashAttn == JNI_TRUE)
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED
        : LLAMA_FLASH_ATTN_TYPE_AUTO;

    if (moeCacheSizeMb > 0) {
        cparams.moe_cache_size = static_cast<size_t>(moeCacheSizeMb) * 1024ULL * 1024ULL;
        cparams.moe_cache_cpu_share = std::max(0.0f, std::min(1.0f, static_cast<float>(moeCacheCpuShare)));
    }

    session->ctx = llama_init_from_model(session->model, cparams);
    if (session->ctx == nullptr) {
        LOGE("Failed to create llama_context for %s", model_path.c_str());
        return 0;
    }

    if (!mmproj_path.empty()) {
        mtmd_context_params mtmd_params = mtmd_context_params_default();
        mtmd_params.use_gpu = (nGpuLayers > 0);
        mtmd_params.n_threads = session->n_threads;
        mtmd_params.flash_attn_type = cparams.flash_attn_type;
        mtmd_params.warmup = false;
        mtmd_params.print_timings = false;
        session->mtmd_ctx = mtmd_init_from_file(mmproj_path.c_str(), session->model, mtmd_params);
        if (session->mtmd_ctx == nullptr) {
            LOGW("Failed to load mmproj VLM projector at %s; falling back to text-only mode", mmproj_path.c_str());
        } else {
            LOGI("Loaded mmproj VLM projector (vision=%d, audio=%d)",
                 mtmd_support_vision(session->mtmd_ctx) ? 1 : 0,
                 mtmd_support_audio(session->mtmd_ctx) ? 1 : 0);
        }
    }

    return reinterpret_cast<jlong>(session.release());
}

JNIEXPORT void JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeUnloadModel(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto * session = reinterpret_cast<LlamaSessionHandle *>(handle);
    session->cancel_requested.store(true);
    {
        std::lock_guard<std::mutex> lock(session->exec_mutex);
    }
    delete session;
    LOGI("Unloaded GGUF native session");
}

JNIEXPORT void JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeCancel(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto * session = reinterpret_cast<LlamaSessionHandle *>(handle);
    session->cancel_requested.store(true);
}

JNIEXPORT void JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeClearKvCache(JNIEnv *, jobject, jlong handle) {
    if (handle == 0) return;
    auto * session = reinterpret_cast<LlamaSessionHandle *>(handle);
    std::lock_guard<std::mutex> lock(session->exec_mutex);
    if (session->ctx != nullptr) {
        llama_memory_clear(llama_get_memory(session->ctx), true);
        session->n_past = 0;
    }
}

JNIEXPORT jstring JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeGetModelMetadata(JNIEnv * env, jobject, jlong handle) {
    if (handle == 0) return env->NewStringUTF("{}");
    auto * session = reinterpret_cast<LlamaSessionHandle *>(handle);
    if (session->model == nullptr) return env->NewStringUTF("{}");

    char desc_buf[256] = {0};
    llama_model_desc(session->model, desc_buf, sizeof(desc_buf));
    const llama_vocab * vocab = llama_model_get_vocab(session->model);

    std::ostringstream json;
    json << "{"
         << "\"description\":\"" << json_escape(desc_buf) << "\","
         << "\"params\":" << llama_model_n_params(session->model) << ","
         << "\"sizeBytes\":" << llama_model_size(session->model) << ","
         << "\"nCtxTrain\":" << llama_model_n_ctx_train(session->model) << ","
         << "\"nCtxActive\":" << session->n_ctx << ","
         << "\"nVocab\":" << (vocab ? llama_vocab_n_tokens(vocab) : 0) << ","
         << "\"nLayers\":" << llama_model_n_layer(session->model) << ","
         << "\"nGpuLayers\":" << session->n_gpu_layers << ","
         << "\"kvQuant\":\"" << json_escape(session->kv_quant_name) << "\","
         << "\"visionSupported\":" << ((session->mtmd_ctx && mtmd_support_vision(session->mtmd_ctx)) ? "true" : "false")
         << "}";
    return env->NewStringUTF(json.str().c_str());
}

JNIEXPORT void JNICALL
Java_com_foldedge_ai_engine_LlamaJniBridge_nativeGenerate(
    JNIEnv * env,
    jobject,
    jlong handle,
    jobjectArray jRoles,
    jobjectArray jContents,
    jobjectArray jImages,
    jint maxTokens,
    jfloat temperature,
    jfloat topP,
    jint topK,
    jfloat minP,
    jfloat repeatPenalty,
    jint seed,
    jobject callback
) {
    if (handle == 0 || callback == nullptr) return;
    auto * session = reinterpret_cast<LlamaSessionHandle *>(handle);
    std::lock_guard<std::mutex> lock(session->exec_mutex);
    session->cancel_requested.store(false);

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onTokenMethod = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V");
    jmethodID onCompleteMethod = env->GetMethodID(cbClass, "onComplete", "(DIDIDI)V");
    jmethodID onErrorMethod = env->GetMethodID(cbClass, "onError", "(Ljava/lang/String;)V");

    auto report_error = [&](const std::string & msg) {
        LOGE("Generation error: %s", msg.c_str());
        jstring jmsg = env->NewStringUTF(msg.c_str());
        env->CallVoidMethod(callback, onErrorMethod, jmsg);
        env->DeleteLocalRef(jmsg);
    };

    if (session->model == nullptr || session->ctx == nullptr) {
        report_error("Model or context is not initialized.");
        return;
    }

    const llama_vocab * vocab = llama_model_get_vocab(session->model);

    // Extract roles and messages
    jsize msgCount = env->GetArrayLength(jRoles);
    std::vector<std::string> roles;
    std::vector<std::string> contents;
    roles.reserve(static_cast<size_t>(msgCount));
    contents.reserve(static_cast<size_t>(msgCount));

    for (jsize i = 0; i < msgCount; ++i) {
        auto jRole = static_cast<jstring>(env->GetObjectArrayElement(jRoles, i));
        auto jContent = static_cast<jstring>(env->GetObjectArrayElement(jContents, i));
        roles.push_back(jstring_to_utf8(env, jRole));
        contents.push_back(jstring_to_utf8(env, jContent));
        env->DeleteLocalRef(jRole);
        env->DeleteLocalRef(jContent);
    }

    // Extract optional image buffers for VLM
    std::vector<std::vector<unsigned char>> image_buffers;
    if (jImages != nullptr) {
        jsize imgCount = env->GetArrayLength(jImages);
        for (jsize i = 0; i < imgCount; ++i) {
            auto jArr = static_cast<jbyteArray>(env->GetObjectArrayElement(jImages, i));
            if (jArr != nullptr) {
                jsize len = env->GetArrayLength(jArr);
                if (len > 0) {
                    std::vector<unsigned char> buf(static_cast<size_t>(len));
                    env->GetByteArrayRegion(jArr, 0, len, reinterpret_cast<jbyte *>(buf.data()));
                    image_buffers.push_back(std::move(buf));
                }
                env->DeleteLocalRef(jArr);
            }
        }
    }

    const bool has_images = !image_buffers.empty() && session->mtmd_ctx != nullptr && mtmd_support_vision(session->mtmd_ctx);
    if (!image_buffers.empty() && !has_images) {
        report_error("Vision projector (mmproj) is not loaded for this GGUF model.");
        return;
    }

    // If images are attached, inject the mtmd media markers into the latest user message if not present
    if (has_images && !contents.empty()) {
        const std::string marker = mtmd_default_marker();
        std::string & last_content = contents.back();
        if (last_content.find(marker) == std::string::npos) {
            std::ostringstream prefixed;
            for (size_t i = 0; i < image_buffers.size(); ++i) {
                prefixed << marker << "\n";
            }
            prefixed << last_content;
            last_content = prefixed.str();
        }
    }

    const std::string prompt = format_chat_prompt(session->model, roles, contents);

    // Clear KV cache for deterministic multi-turn prompt re-evaluation (safe with VLM + system prompt changes)
    llama_memory_clear(llama_get_memory(session->ctx), true);
    session->n_past = 0;

    const auto t_start = std::chrono::steady_clock::now();
    int32_t prefill_tokens = 0;

    if (has_images) {
        std::vector<mtmd_bitmap *> bitmaps;
        mtmd_helper_init_opt opt = mtmd_helper_init_opt_default();
        for (const auto & buf : image_buffers) {
            mtmd_helper_bitmap_wrapper w = mtmd_helper_bitmap_init_from_buf(
                session->mtmd_ctx, buf.data(), buf.size(), false, opt
            );
            if (w.bitmap == nullptr) {
                for (auto * b : bitmaps) mtmd_bitmap_free(b);
                report_error("Failed to decode attached image for VLM inference.");
                return;
            }
            bitmaps.push_back(w.bitmap);
        }

        mtmd_input_chunks * chunks = mtmd_input_chunks_init();
        mtmd_input_text inp_text;
        inp_text.text = prompt.c_str();
        inp_text.add_special = true;
        inp_text.parse_special = true;

        int32_t tok_rc = mtmd_tokenize(
            session->mtmd_ctx, chunks, &inp_text,
            const_cast<const mtmd_bitmap **>(bitmaps.data()), bitmaps.size()
        );
        for (auto * b : bitmaps) mtmd_bitmap_free(b);

        if (tok_rc != 0) {
            mtmd_input_chunks_free(chunks);
            report_error("mtmd_tokenize failed with code " + std::to_string(tok_rc));
            return;
        }

        prefill_tokens = static_cast<int32_t>(mtmd_helper_get_n_tokens(chunks));
        llama_pos new_n_past = 0;
        int32_t eval_rc = mtmd_helper_eval_chunks(
            session->mtmd_ctx,
            session->ctx,
            chunks,
            session->n_past,
            0,
            session->n_batch,
            true,
            &new_n_past
        );
        mtmd_input_chunks_free(chunks);

        if (eval_rc != 0) {
            report_error("mtmd_helper_eval_chunks failed with code " + std::to_string(eval_rc));
            return;
        }
        session->n_past = new_n_past;
    } else {
        // Pure text tokenization + chunked prefill via extended batch API
        int32_t n_prompt = -llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
        if (n_prompt <= 0) {
            report_error("Failed to tokenize prompt.");
            return;
        }
        std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
        if (llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                           tokens.data(), n_prompt, true, true) < 0) {
            report_error("Tokenization buffer mismatch.");
            return;
        }
        if (n_prompt >= session->n_ctx - 16) {
            report_error("Prompt length (" + std::to_string(n_prompt) + ") exceeds context window (" + std::to_string(session->n_ctx) + ").");
            return;
        }
        prefill_tokens = n_prompt;

        llama_batch_ext * batch = llama_batch_ext_init(session->ctx);
        for (int32_t offset = 0; offset < n_prompt; offset += session->n_batch) {
            if (session->cancel_requested.load()) {
                llama_batch_ext_free(batch);
                env->CallVoidMethod(callback, onCompleteMethod, 0.0, prefill_tokens, 0.0, 0, 0.0, static_cast<jint>(session->n_past));
                return;
            }
            llama_batch_ext_clear(batch);
            int32_t chunk = std::min(session->n_batch, n_prompt - offset);
            for (int32_t i = 0; i < chunk; ++i) {
                int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[static_cast<size_t>(offset + i)]);
                llama_pos pos = session->n_past + i;
                llama_batch_ext_set_pos(batch, idx, &pos);
                bool is_last = (offset + i == n_prompt - 1);
                llama_batch_ext_set_output_logits(batch, idx, is_last);
            }
            int32_t rc = llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (rc != 0) {
                llama_batch_ext_free(batch);
                report_error("Prefill decode failed (rc=" + std::to_string(rc) + ").");
                return;
            }
            session->n_past += chunk;
        }
        llama_batch_ext_free(batch);
    }

    const auto t_prefill_end = std::chrono::steady_clock::now();
    const double prefill_sec = std::chrono::duration<double>(t_prefill_end - t_start).count();
    const double prefill_tps = prefill_sec > 1e-6 ? (static_cast<double>(prefill_tokens) / prefill_sec) : 0.0;

    // Configure sampler chain
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (repeatPenalty > 1.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, repeatPenalty, 0.0f, 0.0f));
    }
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        if (topK > 0) llama_sampler_chain_add(smpl, llama_sampler_init_top_k(topK));
        if (topP > 0.0f && topP < 1.0f) llama_sampler_chain_add(smpl, llama_sampler_init_top_p(topP, 1));
        if (minP > 0.0f) llama_sampler_chain_add(smpl, llama_sampler_init_min_p(minP, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        uint32_t rng_seed = seed >= 0 ? static_cast<uint32_t>(seed) : LLAMA_DEFAULT_SEED;
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(rng_seed));
    }

    // Autoregressive token decode loop
    llama_batch_ext * decode_batch = llama_batch_ext_init(session->ctx);
    std::string utf8_pending;
    int32_t decode_tokens = 0;
    double ttft_ms = prefill_sec * 1000.0;
    bool first_token_recorded = false;
    const auto t_decode_start = std::chrono::steady_clock::now();

    const int32_t safe_max = std::min(maxTokens > 0 ? maxTokens : 1024, session->n_ctx - static_cast<int32_t>(session->n_past) - 4);
    for (int32_t step = 0; step < safe_max; ++step) {
        if (session->cancel_requested.load()) break;

        llama_token new_token = llama_sampler_sample(smpl, session->ctx, -1);
        llama_sampler_accept(smpl, new_token);

        if (llama_vocab_is_eog(vocab, new_token)) {
            break;
        }

        if (!first_token_recorded) {
            ttft_ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t_start).count();
            first_token_recorded = true;
        }
        ++decode_tokens;

        char piece_buf[256];
        int32_t piece_len = llama_token_to_piece(vocab, new_token, piece_buf, sizeof(piece_buf), 0, true);
        if (piece_len > 0) {
            utf8_pending.append(piece_buf, static_cast<size_t>(piece_len));
            size_t flush_len = utf8_complete_prefix_len(utf8_pending);
            if (flush_len > 0) {
                std::string to_emit = utf8_pending.substr(0, flush_len);
                utf8_pending.erase(0, flush_len);
                jstring jPiece = env->NewStringUTF(to_emit.c_str());
                env->CallVoidMethod(callback, onTokenMethod, jPiece);
                env->DeleteLocalRef(jPiece);
            }
        }

        // Feed sampled token back into context
        llama_batch_ext_clear(decode_batch);
        int32_t idx = llama_batch_ext_add_token(decode_batch, 0, new_token);
        llama_pos pos = session->n_past;
        llama_batch_ext_set_pos(decode_batch, idx, &pos);
        llama_batch_ext_set_output_logits(decode_batch, idx, true);

        int32_t rc = llama_process(session->ctx, LLAMA_PROCESS_TYPE_DECODE, decode_batch);
        if (rc != 0) {
            LOGW("Decode halted early with rc=%d at step=%d", rc, step);
            break;
        }
        session->n_past += 1;
    }

    if (!utf8_pending.empty()) {
        jstring jTail = env->NewStringUTF(utf8_pending.c_str());
        env->CallVoidMethod(callback, onTokenMethod, jTail);
        env->DeleteLocalRef(jTail);
    }

    const double decode_sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t_decode_start).count();
    const double decode_tps = decode_sec > 1e-6 ? (static_cast<double>(decode_tokens) / decode_sec) : 0.0;

    llama_batch_ext_free(decode_batch);
    llama_sampler_free(smpl);

    env->CallVoidMethod(
        callback,
        onCompleteMethod,
        ttft_ms,
        prefill_tokens,
        prefill_tps,
        decode_tokens,
        decode_tps,
        static_cast<jint>(session->n_past)
    );
}

} // extern "C"
