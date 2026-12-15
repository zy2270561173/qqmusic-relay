@echo off
set "TARGET=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\YunYinWakeAgent.cmd"
if exist "%TARGET%" del "%TARGET%"
echo Removed wake agent startup entry.
