$ErrorActionPreference = 'SilentlyContinue'
function Probe([string]$name, [string]$cmd) {
    $c = Get-Command $cmd
    if ($c) { Write-Output ("{0}: {1}" -f $name, $c.Source) } else { Write-Output ("{0}: NOT FOUND" -f $name) }
}
Probe 'git' 'git.exe'
Probe 'python' 'python.exe'
Probe 'node' 'node.exe'
Probe 'java' 'java.exe'
Write-Output '--- Eclipse Adoptium ---'
Get-ChildItem 'C:\Program Files\Eclipse Adoptium' | ForEach-Object { $_.FullName }
Write-Output '--- LocalAppData Python ---'
Get-ChildItem (Join-Path $env:LOCALAPPDATA 'Programs\Python') | ForEach-Object { $_.FullName }
Write-Output '--- Program Files Python ---'
Get-ChildItem 'C:\Program Files\Python*' | ForEach-Object { $_.FullName }
