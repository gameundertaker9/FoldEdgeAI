# FoldEdge AI — Galaxy Z Fold 8 (12GB RAM) Local LLM / VLM Engine App

**FoldEdge AI**는 삼성 **갤럭시 Z 폴드8 (12GB LPDDR5X · Snapdragon 8 Elite Gen 5 `SM8850` · Hexagon v81 NPU · Adreno 840 GPU · 4:3 폴더블 대화면)**에 최적화된 풀스택 온디바이스 로컬 AI 추론 엔진 앱입니다.

> [!WARNING]
> **실험용 프로젝트 안내 및 면책 조항 (Disclaimer)**
>
> 이 프로젝트는 **개인적인 흥미와 실험 목적**으로 가볍게 진행되는 비영리 실험용 프로젝트이며, 정식·상용 제품으로 진지하게 유지·보수되는 프로젝트가 아닙니다.
>
> - 소프트웨어는 어떠한 보증도 없이 **"있는 그대로(AS IS)"** 제공됩니다.
> - 예고 없이 기능이 변경되거나 중단될 수 있으며, 버그·호환성 문제·과도한 발열·배터리 소모·강제 종료·저장공간/데이터 손실 등이 발생할 수 있습니다.
> - **이 앱을 다운로드·설치·사용하는 과정에서 발생하는 모든 직·간접적 불이익, 기기 이상, 손해에 대해 제작자는 어떠한 책임도 지지 않습니다.** 사용 여부는 전적으로 본인 판단과 책임하에 결정해 주세요.

## 핵심 아키텍처 (Dual-Engine Hybrid)

```
┌──────────────────────────────────────────────────────────────────────────┐
│  Jetpack Compose Material 3 + WindowInfoTracker (Fold 8 2-Pane Adaptive) │
│  [채팅 + VLM]   [모델 허브/HF]   [하드웨어 프로파일러/벤치마크]   [API 서버]  │
└──────────────────────────────────┬───────────────────────────────────────┘
                                   │
                    ┌──────────────▼──────────────┐
                    │     HybridEngineManager      │
                    │  + 12GB RAM Guard (LMKD 방지)│
                    │  + Thermal/Battery Telemetry │
                    └──────┬───────────────┬──────┘
                           │               │
         ┌─────────────────▼──┐         ┌──▼─────────────────────────┐
         │  Engine A           │         │  Engine B                  │
         │  LiteRT-LM 0.21.0   │         │  llama.cpp + libmtmd (JNI) │
         │  + Qualcomm QNN 2.53│         │  libfoldedge_llama.so      │
         │  (.litertlm/.task)  │         │  (.gguf + mmproj VLM)      │
         │  ─────────────────  │         │  ────────────────────────  │
         │  • Hexagon v81 NPU  │         │  • Adreno 840 Vulkan GPU   │
         │  • ML Drift GPU     │         │  • Oryon V3 ARMv8.7 CPU    │
         │  • YNNPACK CPU      │         │  • Direct I/O + Lazy Engram│
         │  • Native Vision    │         │  • MoE Hot Expert RAM 캐시  │
         └────────────────────┘         │  • Q8_0/Q4_0 KV + FlashAttn│
                                        └────────────────────────────┘
                                   │
                    ┌──────────────▼──────────────┐
                    │   Ktor CIO Local API Server  │
                    │   OpenAI 호환 /v1/* + SSE    │
                    │   USB 외부 AI 엔진 모드      │
                    │   (Foreground + WakeLock)    │
                    └─────────────────────────────┘
```

## 12GB RAM 폴드8 최적화 설계

1. **LMKD 방어형 12GB RAM Guard (`MemoryGuard.kt`)**:
   - 안드로이드 17 / One UI 9 환경에서 실제 앱이 안전하게 점유할 수 있는 메모리(~5.5–6.5GB)를 실시간 계산(`ActivityManager.MemoryInfo` + 앱 `totalPss`).
   - 모델 로드 전 `SAFE` / `TIGHT` / `CRITICAL_OOM_RISK` 3단계 판정 및 최적 KV 캐시 양자화(`Q8_0` / `Q4_0`)와 컨텍스트 길이 자동 권고.
   - `Application.onTrimMemory` 콜백과 연동해 메모리 압박 시 KV 캐시를 자동 정리.
2. **Strata 스타일 MoE Flash Streaming (`Qwen4-35B-A3B` / `Qwen3.5-35B-A3B`)**:
   - `LLAMA_LOAD_MODE_DIRECT_IO`: Android 페이지 캐시 폭증을 막아 LMKD 강제종료를 방지하고 UFS 스토리지에서 직접 읽기 수행.
   - `LLAMA_LAZY_MODE_ON`: `Qwen4-35B-A3B`의 20B Engram(PLE) N-gram 테이블을 RAM에 올리지 않고 UFS에서 필요한 행만 On-Demand 조회.
   - `moe_cache_size` / `moe_cache_cpu_share`: 자주 쓰이는 Hot Expert만 12GB RAM 캐시(1.5GB / 2.5GB / 3.5GB 선택)에 상주시키고 캐시 미스는 CPU/Vulkan 하이브리드로 연산.
3. **APK 다이어트 & Hexagon v81 타겟팅**:
   - `qnn-runtime:2.53.0`에서 폴드8(`Hexagon v81` / `SM8850`)과 폴드7(`Hexagon v79` / `SM8750`) 핵심 바이너리(`libQnnHtp.so`, `libQnnHtpPrepare.so`, `libQnnSystem.so`, `libQnnHtpV81Stub/Skel.so`, `libQnnHtpV79Stub/Skel.so`)만 유지하고 레거시 v66–v75 라이브러리를 제외해 APK 크기를 110MB 이상 절감.
   - `useLegacyPackaging = true` 및 `<uses-native-library android:name="libcdsprpc.so" />` 선언으로 비루팅 순정 폴드8에서 즉시 NPU FastRPC 접근 가능.
4. **12GB 폴드8 추천 모델 티어**:
   - **Hexagon v81 NPU 주력 (`.litertlm`)**: Gemma 3 1B IT (~0.6GB), Qwen 2.5 1.5B (~1.6GB), Gemma 3n E2B Multimodal (~3.1GB)
   - **GGUF 데일리/VLM 주력 (`.gguf`)**: Qwen 3 4B Q4_K_M (~2.5GB, 8K ctx), SmolVLM2 2.2B + mmproj (~2.0GB), Qwen 2.5 VL 3B + mmproj (~2.6GB)
   - **12GB 최대 밀집 모델**: Qwen 3 8B Q4_K_M (~5.0GB, `mmap` + `Q4_0 KV` + 4K ctx)
   - **MoE Flash Streaming (`DirectIO + Lazy Engram`)**: Qwen4-35B-A3B (`IQ2_XXS`), Qwen3.5-35B-A3B (`IQ3_XXS`)

## APK 다운로드 (GitHub Release)

153MB 크기의 빌드된 APK는 Git 단일 파일 용량 제한(100MB) 때문에 저장소 커밋이 아닌 **[GitHub Releases](https://github.com/gameundertaker9/FoldEdgeAI/releases)** 페이지에서 배포합니다.

- `v*` 형식의 Git 태그(예: `v1.0.0-fold8`)를 푸시하거나 Actions 탭에서 **Build & Release ARM64 APK** 워크플로우를 수동 실행하면 GitHub Actions가 자동으로 빌드·테스트 후 APK 및 `.sha256` 파일을 Release에 첨부합니다.
- 다운로드 후 설치:
  ```bash
  adb install -r FoldEdgeAI-v1.0.0-fold8-arm64-debug.apk
  ```

## 빌드 및 설치 방법

```bash
# 0. 외부 네이티브 의존성 받기 (고정 커밋 llama.cpp + Vulkan-Headers + moshi.cpp 패치 적용)
chmod +x scripts/setup-deps.sh
./scripts/setup-deps.sh

# 1. local.properties에 Android SDK 경로 설정 (예: sdk.dir=/path/to/android-sdk)
#    필요 구성요소: compileSdk 36, NDK 27.3.13750724, CMake 3.31.6

# 2. ARM64 APK 빌드 & 유닛/API 서버 테스트
./gradlew assembleDebug testDebugUnitTest

# 3. 갤럭시 Z 폴드8 USB 디버깅 연결 후 설치
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## USB 외부 소형 AI 엔진 모드 (PC / 노트북 연결)

폴드8을 USB-C 케이블로 PC에 연결해 Wi-Fi나 기내 모드 환경에서도 외장 OpenAI 호환 추론 노드로 사용할 수 있습니다. (`InferenceServerService`의 `PARTIAL_WAKE_LOCK`으로 화면을 꺼도 유지)

1. 폴드8에서 **FoldEdge AI** 실행 → 모델 로드 → **[API 서버]** 탭에서 **서버 시작**
2. PC에서 브릿지 스크립트 실행:
   - macOS / Linux: `./scripts/fold8-usb-bridge.sh 11434`
   - Windows PowerShell: `.\scripts\fold8-usb-bridge.ps1 -Port 11434`
   - (수동 설정: `adb forward tcp:11434 tcp:11434`)
3. PC의 VS Code(Continue/Cline), Cursor, Python OpenAI SDK 등에서 Base URL을 `http://127.0.0.1:11434/v1`로 지정

```bash
curl http://127.0.0.1:11434/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{
    "model": "foldedge-local",
    "stream": true,
    "messages": [{"role": "user", "content": "안녕 폴드8!"}]
  }'
```

## 지원 엔드포인트
- `GET /health` — 서버/모델 활성 상태
- `GET /v1/models` — 로드된 모델 목록 (Bearer 인증 선택)
- `GET /v1/telemetry` — 실시간 RAM / 발열 / TTFT / Decode TPS
- `POST /v1/chat/completions` — 블로킹 JSON 및 실시간 SSE 스트리밍 + Base64 VLM 이미지 입력

## 라이선스 및 서드파티 고지

- 자체 소스 코드는 [MIT License](LICENSE)로 제공됩니다(`Copyright (c) 2026 gameundertaker9`).
- 빌드 시 내려받거나 APK에 포함되는 외부 라이브러리·런타임(`llama.cpp`, `Vulkan-Headers`, `LiteRT-LM`, Qualcomm `qnn-runtime` 등)은 각 제공자의 라이선스를 따르며, 상세 내용은 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)를 참고해 주세요.
