cmake_minimum_required(VERSION 3.22.1)
project(foldedge_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

# Paths to vendored llama.cpp & Vulkan headers
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")
set(VULKAN_HEADERS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/Vulkan-Headers/include")

# Disable standalone CLI/tests/tools/server; enable standalone libmtmd for VLM
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)

# GGML tuning for Galaxy Z Fold 8 (Snapdragon 8 Elite Gen 5, Oryon V3 ARM64 + Adreno 840 Vulkan)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Snapdragon 8 Elite Gen 5 (Oryon V3) supports ARMv8.7+ with dotprod, fp16, i8mm
    set(GGML_CPU_ARM_ARCH "armv8.7-a+dotprod+fp16+i8mm" CACHE STRING "" FORCE)
endif()

option(FOLDEDGE_ENABLE_VULKAN "Enable Adreno Vulkan GPU backend in llama.cpp" ON)
if (FOLDEDGE_ENABLE_VULKAN)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
    set(Vulkan_INCLUDE_DIR "${VULKAN_HEADERS_DIR}" CACHE PATH "" FORCE)
    if (DEFINED ANDROID_NDK)
        find_library(ANDROID_VULKAN_LIB vulkan)
        if (ANDROID_VULKAN_LIB)
            set(Vulkan_LIBRARY "${ANDROID_VULKAN_LIB}" CACHE FILEPATH "" FORCE)
        endif()
    endif()
else()
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
endif()

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")

add_library(foldedge_llama SHARED
    foldedge_llama_jni.cpp
)

target_include_directories(foldedge_llama PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/tools/mtmd"
)

find_library(LOG_LIB log)
find_library(ANDROID_LIB android)

target_link_libraries(foldedge_llama PRIVATE
    llama
    mtmd
    ggml
    ${LOG_LIB}
    ${ANDROID_LIB}
    dl
)

if (FOLDEDGE_ENABLE_VULKAN)
    target_compile_definitions(foldedge_llama PRIVATE FOLDEDGE_HAS_VULKAN=1)
endif()
