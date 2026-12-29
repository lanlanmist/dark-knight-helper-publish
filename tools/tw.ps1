# 台服 MuMu 探查辅助：截图 / 点击 / 滑动 / 尺寸校验
# 用法: . .\tools\tw.ps1; Shot 01_adventure; Tap 1073 1015; Sleep-ms 2000
$script:Adb = 'E:\Games\MuMu Player 12\nx_main\adb.exe'
$script:Serial = 'emulator-5554'
$script:CapDir = Join-Path $PSScriptRoot '..\docs\captures\2026-12-25'

function Shot([string]$name, [int]$waitMs = 0) {
    if ($waitMs -gt 0) { Start-Sleep -Milliseconds $waitMs }
    $remote = "/sdcard/cap_$name.png"
    $local = Join-Path $script:CapDir "$name.png"
    & $script:Adb -s $script:Serial shell screencap -p $remote
    & $script:Adb -s $script:Serial pull $remote $local 2>$null | Out-Null
    & $script:Adb -s $script:Serial shell rm -f $remote
    $local
}

function Tap([int]$x, [int]$y, [int]$waitMs = 1200) {
    & $script:Adb -s $script:Serial shell input tap $x $y
    if ($waitMs -gt 0) { Start-Sleep -Milliseconds $waitMs }
}

function Swipe([int]$x1, [int]$y1, [int]$x2, [int]$y2, [int]$durMs = 400, [int]$waitMs = 800) {
    & $script:Adb -s $script:Serial shell input swipe $x1 $y1 $x2 $y2 $durMs
    if ($waitMs -gt 0) { Start-Sleep -Milliseconds $waitMs }
}

function WmSize() {
    & $script:Adb -s $script:Serial shell wm size
}
