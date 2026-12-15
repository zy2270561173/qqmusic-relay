@echo off
setlocal
set "APP=%~dp0..\.."
set "STARTUP=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup"
set "TARGET=%STARTUP%\YunYinWakeAgent.cmd"
> "%TARGET%" echo @echo off
>>"%TARGET%" echo set ELECTRON_RUN_AS_NODE=1
>>"%TARGET%" echo "%APP%\YunYin.exe" "%~dp0wake-agent.js"
echo Installed: %TARGET%
echo Starting wake agent now...
start "" /min cmd /c ""%TARGET%""
