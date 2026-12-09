@echo off
setlocal
rem Usage:
rem   scripts\adb_debug.bat                  USB debugging (adb devices must list the box)
rem   scripts\adb_debug.bat 192.168.1.20     ADB over LAN (box IP, network debugging on)
set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
set "APK=%~dp0..\app\build\outputs\apk\debug\app-debug.apk"
set "PKG=com.muyun.yunyin.tv"

if not exist "%APK%" (
  echo [ERROR] APK not found: %APK%
  echo Run: gradlew.bat assembleDebug
  exit /b 1
)

if not "%~1"=="" (
  echo [1/5] Connecting to %1:5555 ...
  "%ADB%" connect %1:5555
) else (
  echo [1/5] Using USB device ...
)

echo.
echo [2/5] Devices:
"%ADB%" devices -l
set "DEVCOUNT=0"
for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do if "%%b"=="device" set /a DEVCOUNT+=1
if %DEVCOUNT%==0 (
  echo [ERROR] No authorized adb device.
  echo   USB: enable "USB debugging" on the box and tap "Allow" on the TV screen.
  echo   LAN: enable "Network debugging / ADB" then run: scripts\adb_debug.bat ^<box-ip^>
  exit /b 1
)
echo Found %DEVCOUNT% device^(s^).
echo.

echo [3/5] Installing APK ...
"%ADB%" install -r "%APK%"
if errorlevel 1 (
  echo [ERROR] Install failed. Allow "unknown sources" / USB install on the box and retry.
  exit /b 1
)
echo.
echo [4/5] Launching App ...
"%ADB%" shell am force-stop %PKG%
"%ADB%" shell am start -n %PKG%/.MainActivity
timeout /t 4 /nobreak >nul

echo.
echo [5/5] Recent logcat:
"%ADB%" logcat -d -t 150 -v brief | findstr /i "yunyin AndroidRuntime FATAL"
if not "%~1"=="" (
  echo.
  echo === TV LAN API http://%1:31890/api/info ===
  curl -s --max-time 5 http://%1:31890/api/info
  echo.
  curl -s --max-time 5 http://%1:31890/api/queue
  echo.
)
echo.
echo Done. For protocol checks run: python scripts\verify_tv_lan.py ^<box-ip^>
endlocal
