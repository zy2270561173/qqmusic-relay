@echo off
REM Unit tests runner for Windows.
REM AGP's testDebugUnitTest writes the test JVM classpath into an @argfile which
REM java parses using the system ANSI code page; when the project path contains
REM non-ASCII characters (e.g. Chinese) the classpath is decoded incorrectly and
REM the test class fails to load. This script passes the classpath directly.
setlocal enabledelayedexpansion
cd /d "%~dp0.."

echo [1/2] Compiling...
call gradlew.bat compileDebugUnitTestKotlin --console=plain -q
if errorlevel 1 exit /b 1

set GC=%USERPROFILE%\.gradle\caches\modules-2\files-2.1
set CP=app\build\tmp\kotlin-classes\debugUnitTest;app\build\tmp\kotlin-classes\debug

for /f "delims=" %%F in ('dir /b /s "%GC%\org.jetbrains.kotlin\kotlin-stdlib\2.2.10\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\org.jetbrains.kotlinx\kotlinx-serialization-json-jvm\1.7.3\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\org.jetbrains.kotlinx\kotlinx-serialization-core-jvm\1.7.3\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\junit\junit\4.13.2\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\org.hamcrest\hamcrest-core\1.3\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\com.squareup.okhttp3\okhttp\4.12.0\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\com.squareup.okio\okio-jvm\3.9.0\*.jar" 2^>nul') do set CP=!CP!;%%F
for /f "delims=" %%F in ('dir /b /s "%GC%\org.jetbrains.kotlinx\kotlinx-coroutines-core-jvm\1.10.2\*.jar" 2^>nul') do set CP=!CP!;%%F

echo [2/2] Running QqJsonTest...
java -cp "!CP!" org.junit.runner.JUnitCore com.muyun.yunyin.android.api.QqJsonTest com.muyun.yunyin.android.remote.LanProtocolTest com.muyun.yunyin.android.api.AuthTokenTest com.muyun.yunyin.android.api.MvTest com.muyun.yunyin.android.data.UpdateTest com.muyun.yunyin.android.remote.RemoteTest com.muyun.yunyin.android.remote.WsTest com.muyun.yunyin.android.api.SponsorTest com.muyun.yunyin.android.api.TvLoginTest com.muyun.yunyin.android.api.MiscTest com.muyun.yunyin.android.api.SearchSourceTest
