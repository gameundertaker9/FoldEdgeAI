#!/usr/bin/env bash
# FoldEdge AI — USB External AI Engine Bridge (macOS / Linux)
# Connects your Galaxy Z Fold 8 via USB-C and exposes its on-device NPU/GPU OpenAI API on localhost.

set -euo pipefail

PORT="${1:-11434}"

if ! command -v adb >/dev/null 2>&1; then
  echo "[Error] 'adb'가 설치되어 있지 않습니다. Android Platform Tools를 설치해 주세요."
  exit 1
fi

echo "[FoldEdge USB Bridge] 연결된 갤럭시 Z 폴드8 확인 중..."
adb wait-for-device
DEVICE=$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')
echo "  -> 연결됨: ${DEVICE}"

echo "[FoldEdge USB Bridge] USB 포트 포워딩 설정: PC localhost:${PORT} <-> Fold8 localhost:${PORT}"
adb forward "tcp:${PORT}" "tcp:${PORT}"

echo "[FoldEdge USB Bridge] 폴드8 추론 엔진 상태 확인 중..."
if curl -fsS "http://127.0.0.1:${PORT}/v1/telemetry"; then
  echo ""
  echo "============================================================"
  echo "  Fold 8 외부 AI 엔진 준비 완료!"
  echo "  OpenAI Base URL : http://127.0.0.1:${PORT}/v1"
  echo "  종료 시 정리    : adb forward --remove tcp:${PORT}"
  echo "============================================================"
else
  echo ""
  echo "[안내] 포트 포워딩은 완료되었습니다. 폴드8 FoldEdge AI 앱의 [API 서버] 탭에서 '서버 시작'을 눌러주세요."
fi
