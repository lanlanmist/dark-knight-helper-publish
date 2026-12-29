@echo off
setlocal EnableExtensions EnableDelayedExpansion

rem ==========================================================================
rem One-click cleanup for TW emulator login failure (error 1-2-0 etc.)
rem   1. Delete MITM capture residue in settings global: http_proxy,
rem      global_http_proxy_host, global_http_proxy_port,
rem      global_http_proxy_exclusion_list, global_proxy_pac_url
rem   2. Delete capture residue in /data/local/tmp:
rem      cacerts/ dir, *.pcap, tw_mitm_ca.pem, g.log
rem   3. Reboot the emulator to restore the system CA store after deleting
rem      cacerts (bind mounts point at deleted files until reboot), verify
rem      the CA count, and relaunch the accelerator app for VPN
rem   4. Remove leftover adb port mappings (7912 / 8888 / 8899)
rem   5. Remove leftover accessibility binding of this toolbox (landosol)
rem   6. Read-only checks: /etc/hosts, iptables nat/filter, proxy keys, VPN tun0
rem   7. Optionally restart the TW game to retry login (asks y/N)
rem
rem Notes:
rem   - This script does NOT connect or switch the accelerator (system VPN app).
rem     After cleanup make sure the accelerator is connected with a non-mainland
rem     node (global mode), then restart the game and retry login.
rem   - Optional env var: ADB_EXE = full path of adb.exe
rem     (default: E:\Games\MuMu Player 12\nx_main\adb.exe)
rem   - Optional env var: ACCEL_PKG = package name of your accelerator app, used
rem     to auto-launch it after reboot (when unset, launch it manually).
rem   - Keep this file pure ASCII: cmd mis-parses Chinese UTF-8 batch files.
rem ==========================================================================

set "PKG=tw.sonet.princessconnect"
set "A11Y_HINT=landosol"
set "TmpOut=%TEMP%\tw_cleanup_out.txt"
set "TmpDev=%TEMP%\tw_cleanup_dev.txt"
set "TmpHit=%TEMP%\tw_cleanup_hit.txt"

rem ---- 1. locate adb.exe ----
set "ADB="
if defined ADB_EXE if exist "%ADB_EXE%" set "ADB=%ADB_EXE%"
if not defined ADB if exist "E:\Games\MuMu Player 12\nx_main\adb.exe" set "ADB=E:\Games\MuMu Player 12\nx_main\adb.exe"
if not defined ADB for /f "delims=" %%i in ('where adb 2^>nul') do if not defined ADB set "ADB=%%i"
if not defined ADB (
    echo [ERROR] adb.exe not found. Set env ADB_EXE to MuMu adb.exe and retry.
    pause
    exit /b 1
)
echo [INFO] adb: %ADB%

rem ---- 2. pick an online device (prefer the one with the TW game) ----
set "SERIAL="
call :list_devices
if not defined SERIAL (
    echo [INFO] No online device, trying adb connect 127.0.0.1:7555 ...
    "%ADB%" connect 127.0.0.1:7555 >nul 2>&1
    call :list_devices
)
if not defined SERIAL (
    echo [ERROR] No emulator device available. Start MuMu with ADB enabled first.
    pause
    exit /b 1
)
echo [INFO] device: %SERIAL%

rem ---- 3. try adb root (needed to read iptables / delete root-owned residue) ----
"%ADB%" -s %SERIAL% root >nul 2>&1
"%ADB%" -s %SERIAL% wait-for-device >nul 2>&1
"%ADB%" -s %SERIAL% shell id > "%TmpOut%" 2>&1
set "IDENT="
set /p IDENT=<"%TmpOut%"
echo [INFO] shell id: %IDENT%

rem ---- 4. clean settings global proxy keys ----
echo.
echo [1/6] Cleaning global http proxy keys (settings global) ...
for %%k in (http_proxy global_http_proxy_host global_http_proxy_port global_http_proxy_exclusion_list global_proxy_pac_url) do (
    "%ADB%" -s %SERIAL% shell settings delete global %%k >nul 2>&1
)
call :check_proxy

rem ---- 5. clean /data/local/tmp capture residue ----
echo.
echo [2/6] Cleaning /data/local/tmp residue (cacerts / pcap / CA pem / g.log) ...
"%ADB%" -s %SERIAL% shell "rm -rf /data/local/tmp/cacerts; rm -f /data/local/tmp/*.pcap /data/local/tmp/tw_mitm_ca.pem /data/local/tmp/g.log" >> "%TmpOut%" 2>&1
echo Remaining files:
"%ADB%" -s %SERIAL% shell "ls -la /data/local/tmp"

rem ---- 5b. reboot emulator to restore the system CA store ----
echo.
echo [3/6] Rebooting emulator to restore system CA store after deleting cacerts ...
"%ADB%" -s %SERIAL% reboot >nul 2>&1
ping -n 6 127.0.0.1 >nul
set "BOOTED="
for /l %%i in (1,1,60) do (
    if not defined BOOTED (
        "%ADB%" -s %SERIAL% shell getprop sys.boot_completed 2>nul | findstr /c:"1" >nul && set "BOOTED=1"
        if not defined BOOTED (
            "%ADB%" connect %SERIAL% >nul 2>&1
            ping -n 3 127.0.0.1 >nul
        )
    )
)
if defined BOOTED (
    echo Boot completed, system CA store restored.
) else (
    echo [WARN] Boot not confirmed after 120s, check the emulator manually.
)
"%ADB%" -s %SERIAL% root >nul 2>&1
"%ADB%" -s %SERIAL% wait-for-device >nul 2>&1
"%ADB%" -s %SERIAL% shell id > "%TmpOut%" 2>&1
set /p IDENT=<"%TmpOut%"
echo System CA count now, 145 expected:
"%ADB%" -s %SERIAL% shell "ls /system/etc/security/cacerts | wc -l"
echo Starting accelerator VPN app, tap Connect VPN manually afterwards.
if defined ACCEL_PKG "%ADB%" -s %SERIAL% shell monkey -p %ACCEL_PKG% -c android.intent.category.LAUNCHER 1 >nul 2>&1

rem ---- 6. remove leftover adb port mappings ----
echo.
echo [4/6] Removing adb port mappings 7912 / 8888 / 8899 ...
for %%p in (7912 8888 8899) do (
    "%ADB%" -s %SERIAL% reverse --remove tcp:%%p >nul 2>&1
    "%ADB%" -s %SERIAL% forward --remove tcp:%%p >nul 2>&1
)
echo Current adb reverse / forward mappings; empty means clean:
"%ADB%" -s %SERIAL% reverse --list
"%ADB%" -s %SERIAL% forward --list

rem ---- 7. remove leftover accessibility binding ----
echo.
echo [5/6] Checking accessibility binding ...
"%ADB%" -s %SERIAL% shell settings get secure enabled_accessibility_services > "%TmpOut%" 2>&1
set "A11Y="
set /p A11Y=<"%TmpOut%"
echo enabled_accessibility_services: %A11Y%
if /i not "%A11Y%"=="null" (
    if not "%A11Y%"=="" (
        echo(!A11Y!| findstr /i "%A11Y_HINT%" >nul
        if not errorlevel 1 (
            "%ADB%" -s %SERIAL% shell settings delete secure enabled_accessibility_services >nul 2>&1
            "%ADB%" -s %SERIAL% shell settings put secure accessibility_enabled 0 >nul 2>&1
            echo Removed leftover accessibility binding of this toolbox.
        )
    )
)

rem ---- 8. read-only checks: hosts / iptables ----
echo.
echo [6/6] Checking hosts and iptables, read-only ...
"%ADB%" -s %SERIAL% shell "cat /etc/hosts" > "%TmpOut%" 2>&1
findstr /i "so-net princessconnect 10.0.2.2 8888" "%TmpOut%" >nul
if not errorlevel 1 (
    echo [WARN] suspicious entries in /etc/hosts, please verify and restore:
    type "%TmpOut%"
) else (
    echo hosts OK.
)
"%ADB%" -s %SERIAL% shell "iptables -t nat -S" > "%TmpOut%" 2>&1
"%ADB%" -s %SERIAL% shell "iptables -S" >> "%TmpOut%" 2>&1
findstr /i /c:"DNAT" /c:"REDIRECT" /c:"8888" /c:"7912" "%TmpOut%" > "%TmpHit%" 2>nul
if not errorlevel 1 (
    echo [WARN] found rules that look like capture redirects, ignore built-in ones:
    type "%TmpHit%"
) else (
    echo iptables OK: no capture redirect rules.
)
echo(!IDENT!| findstr /c:"uid=0" >nul
if errorlevel 1 echo [HINT] shell is not root, iptables check may be inaccurate; main residue is proxy keys and /data/local/tmp.

rem ---- 9. summary ----
echo.
echo ================================
echo Cleanup done, verify:
call :check_proxy
"%ADB%" -s %SERIAL% shell "ip addr show tun0" > "%TmpOut%" 2>&1
set "TUN=down"
findstr /c:"inet " "%TmpOut%" >nul && set "TUN=up"
echo VPN tunnel: %TUN%
if /i "%TUN%"=="down" echo [HINT] VPN down: open your accelerator app and connect with a non-mainland node in global mode, then restart the game.
echo ================================
echo.

rem ---- 10. optional: restart the TW game ----
set "RESTART="
set /p RESTART=Restart TW game (tw.sonet.princessconnect) now to retry login? [y/N]:
if /i "%RESTART%"=="y" (
    "%ADB%" -s %SERIAL% shell am force-stop %PKG%
    "%ADB%" -s %SERIAL% shell monkey -p %PKG% -c android.intent.category.LAUNCHER 1 >nul 2>&1
    echo Game restarted. Wait for title screen, then tap Touch To Start to retry login.
)

del "%TmpOut%" >nul 2>&1
del "%TmpDev%" >nul 2>&1
del "%TmpHit%" >nul 2>&1
pause
exit /b 0

:list_devices
set "SERIAL="
"%ADB%" devices > "%TmpDev%" 2>nul
for /f "usebackq skip=1 tokens=1,2" %%a in ("%TmpDev%") do (
    if "%%b"=="device" if not defined SERIAL (
        "%ADB%" -s %%a shell pm list packages %PKG% 2>nul | findstr /i /c:"package:%PKG%" >nul && set "SERIAL=%%a"
    )
)
if not defined SERIAL (
    for /f "usebackq skip=1 tokens=1,2" %%a in ("%TmpDev%") do (
        if "%%b"=="device" if not defined SERIAL set "SERIAL=%%a"
    )
)
exit /b 0

:check_proxy
"%ADB%" -s %SERIAL% shell settings get global http_proxy > "%TmpOut%" 2>&1
set "PROXY="
set /p PROXY=<"%TmpOut%"
echo http_proxy = %PROXY%
if /i "%PROXY%"=="null" (
    echo   PASS: system global proxy is empty.
) else (
    if "%PROXY%"=="" (
        echo   PASS: system global proxy is empty.
    ) else (
        echo   [WARN] http_proxy is still %PROXY%, run manually: adb shell settings delete global http_proxy
    )
)
exit /b 0
