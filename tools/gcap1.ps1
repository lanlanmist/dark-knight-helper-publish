param([int]$Slot = 1, [int]$X = 0, [string]$Tag = 'g')

. (Join-Path $PSScriptRoot 'tw.ps1')

$iconX = @(480, 1020, 1558)
if ($X -gt 0) { $x = $X } else { $x = $iconX[$Slot - 1] }

Tap $x 607 1400
Shot ($Tag + '_a1') | Out-Null
Swipe 960 720 960 340 450 800
Shot ($Tag + '_a2') | Out-Null
Swipe 960 720 960 340 450 800
Shot ($Tag + '_a3') | Out-Null
Tap 1170 155 800
Shot ($Tag + '_b1') | Out-Null
Swipe 960 720 960 340 450 800
Shot ($Tag + '_b2') | Out-Null
Swipe 960 720 960 340 450 800
Shot ($Tag + '_b3') | Out-Null
Tap 958 955 1000
Write-Output ('done ' + $Tag)
