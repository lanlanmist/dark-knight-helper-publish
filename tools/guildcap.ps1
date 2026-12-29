param([string]$Prefix = 'guild', [int]$Slots = 3)

. (Join-Path $PSScriptRoot 'tw.ps1')

$iconX = @(480, 1020, 1558)

for ($s = 0; $s -lt $Slots; $s++) {
    $tag = "$Prefix`_s$($s + 1)"
    Tap $iconX[$s] 607 1300
    Shot ($tag + '_a1') | Out-Null
    Swipe 960 720 960 340 450 800
    Shot ($tag + '_a2') | Out-Null
    Swipe 960 720 960 340 450 800
    Shot ($tag + '_a3') | Out-Null
    Tap 1170 155 800
    Shot ($tag + '_b1') | Out-Null
    Swipe 960 720 960 340 450 800
    Shot ($tag + '_b2') | Out-Null
    Swipe 960 720 960 340 450 800
    Shot ($tag + '_b3') | Out-Null
    Tap 958 955 1100
    Write-Output $tag
}
