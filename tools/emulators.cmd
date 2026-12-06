@echo off
rem Boots the two test phones without windows: "Convoy A" (emulator-5554) and "Convoy B" (emulator-5556).
rem Each runs in its own minimised console; close it, or run  tools\emulators.cmd stop,  to shut them down.
setlocal
set "ANDROID_HOME=%USERPROFILE%\android-dev\sdk"
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
set "ADB=%ANDROID_HOME%\platform-tools\adb.exe"

if /i "%~1"=="stop" (
    "%ADB%" -s emulator-5554 emu kill
    "%ADB%" -s emulator-5556 emu kill
    exit /b 0
)

set "OPTS=-no-window -no-audio -no-boot-anim -no-snapshot-save -gpu swiftshader_indirect"
start "Convoy A" /min "%ANDROID_HOME%\emulator\emulator.exe" -avd convoy_a -port 5554 %OPTS%
start "Convoy B" /min "%ANDROID_HOME%\emulator\emulator.exe" -avd convoy_b -port 5556 %OPTS%
echo Booting Convoy A and Convoy B (about 2 minutes). Check with: "%ADB%" devices
