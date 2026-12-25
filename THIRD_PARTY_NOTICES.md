# Third-Party Notices

이 저장소의 [LICENSE](LICENSE)(MIT License)는 **FoldEdge AI 자체 소스 코드에만 적용**됩니다.
빌드 시 내려받거나 APK에 패키징되는 서드파티 소스·라이브러리·런타임 바이너리는 **각 원저작자 및 제공자의 라이선스/이용약관**을 따릅니다.

## 빌드 시 내려받는 네이티브 의존성 (`scripts/setup-deps.sh`)

- **`llama.cpp`** (`ggml-org/llama.cpp`, commit `9c6a37dab2ee86d34a054ec69a984fc26c108d56`)
  - 라이선스: MIT License (`Copyright (c) 2023-2026 The ggml authors`)
  - 참고: `patches/llama-cpp-moshi-header.patch`로 Android NDK 호환성 패치를 적용하여 빌드합니다.
- **`Vulkan-Headers`** (`KhronosGroup/Vulkan-Headers`, commit `b32b336a4e540ca06c830c48deee337b6f5bca20`)
  - 라이선스: Apache-2.0 등 (`Copyright 2015-2026 The Khronos Group Inc.`, 업스트림 `LICENSE.md` 참조)

## 주요 Gradle / Maven 의존성 (`app/build.gradle.kts`)

APK 및 빌드 결과물에 포함되는 아래 외부 라이브러리/런타임은 각 제공자의 라이선스 및 재배포 조건을 준수해야 합니다.

- **Qualcomm QNN Runtime** (`com.qualcomm.qti:qnn-runtime:2.53.0`) — Qualcomm SDK/런타임 이용약관 및 라이선스 적용 (독점 바이너리 포함 가능)
- **Google LiteRT / LiteRT-LM** (`com.google.ai.edge.litertlm:litertlm-android:0.21.0`, `com.google.ai.edge.litert:litert-npu-runtime-qualcomm:2.5.0`) — 각 아티팩트 및 포함된 Qualcomm 런타임의 라이선스·이용약관 적용
- **AndroidX / Jetpack Compose** (`androidx.core`, `activity-compose`, `lifecycle`, `window`, `compose-bom`) — 업스트림 라이선스 참조 (Apache-2.0)
- **Kotlinx (`coroutines`, `serialization`) & Ktor (`ktor-server-*`)** — 업스트림 라이선스 참조 (Apache-2.0)
- **OkHttp** (`com.squareup.okhttp3:okhttp:4.12.0`) — 업스트림 라이선스 참조 (Apache-2.0)
- **JUnit** (`junit:junit:4.13.2`, 테스트 전용) — 업스트림 라이선스 참조 (EPL-1.0)

## 모델 파일 안내

이 저장소와 Release APK에는 AI 모델 가중치(`.litertlm`, `.gguf` 등)가 포함되어 있지 않습니다. Hugging Face 등에서 사용자가 직접 내려받는 모델은 해당 모델의 개별 라이선스(예: Apache-2.0, Gemma Terms of Use, Qwen 라이선스 등)를 따릅니다.
