# FoldEdge AI — USB External AI Engine Bridge (Windows PowerShell)
# Usage: .\fold8-usb-bridge.ps1 -Port 11434

param(
    [int]$Port = 11434
)

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    Write-Error "'adb'가 PATH에 없습니다. Android Platform Tools를 설치해 주세요."
    exit 1
}

Write-Host "[FoldEdge USB Bridge] 연결된 갤럭시 Z 폴드8 대기 중..." -ForegroundColor Cyan
adb wait-for-device
adb forward "tcp:$Port" "tcp:$Port"

Write-Host "[FoldEdge USB Bridge] 폴드8 외부 AI 엔진 상태 확인 중..." -ForegroundColor Cyan
try {
    $resp = Invoke-RestMethod -Uri "http://127.0.0.1:$Port/v1/telemetry" -TimeoutSec 3
    $resp | ConvertTo-Json -Depth 4
    Write-Host "============================================================" -ForegroundColor Green
    Write-Host "  Fold 8 외부 AI 엔진 준비 완료!" -ForegroundColor Green
    Write-Host "  OpenAI Base URL : http://127.0.0.1:$Port/v1" -ForegroundColor Green
    Write-Host "============================================================" -ForegroundColor Green
} catch {
    Write-Host "[안내] USB 포트 포워딩은 완료되었습니다. 폴드8 FoldEdge AI 앱 [API 서버] 탭에서 '서버 시작'을 눌러주세요." -ForegroundColor Yellow
}
