@echo off
rem Builds Convoy.apk using the local toolchain in %USERPROFILE%\android-dev.
rem Output: Convoy.apk next to this script. Send that file to everyone's phone.
setlocal
set "JAVA_HOME=%USERPROFILE%\android-dev\jdk21"
set "ANDROID_HOME=%USERPROFILE%\android-dev\sdk"
cd /d "%~dp0"

if not exist "app\google-services.json" (
    echo WARNING: app\google-services.json is missing. The app will build, but only show a "setup needed" screen. See README.md.
)

call "%~dp0gradlew.bat" assembleRelease
if errorlevel 1 (
    echo.
    echo Build failed.
    exit /b 1
)
copy /y "app\build\outputs\apk\release\app-release.apk" "Convoy.apk" >nul
echo.
echo Built: %~dp0Convoy.apk
