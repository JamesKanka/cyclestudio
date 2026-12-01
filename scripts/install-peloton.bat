@echo off
setlocal enabledelayedexpansion

echo ========================================================
echo         CycleStudio - Peloton Bike Installer
echo ========================================================
echo.

where adb >nul 2>nul
if errorlevel 1 (
    echo ERROR: 'adb' ^(Android Platform Tools^) was not found in PATH.
    echo Download Platform Tools from:
    echo   https://developer.android.com/tools/releases/platform-tools
    echo Unzip it, add it to PATH ^(or put adb.exe in this folder^), and run again.
    pause
    exit /b 1
)

set "APK_FILE=%~1"
if "%APK_FILE%"=="" (
    if exist "%~dp0CycleStudio-latest.apk" set "APK_FILE=%~dp0CycleStudio-latest.apk"
)
if "%APK_FILE%"=="" (
    if exist "%~dp0..\cyclestudio\app\build\outputs\apk\release\app-release.apk" set "APK_FILE=%~dp0..\cyclestudio\app\build\outputs\apk\release\app-release.apk"
)

set "TMP_APK="
if "%APK_FILE%"=="" (
    set /p "INPUT_SRC=Paste the CycleStudio APK download link (or path to .apk): "
    set "INPUT_SRC=!INPUT_SRC:"=!"
    if exist "!INPUT_SRC!" (
        set "APK_FILE=!INPUT_SRC!"
    ) else (
        set "TMP_APK=%TEMP%\CycleStudio-latest.apk"
        echo Downloading CycleStudio APK...
        curl -fL "!INPUT_SRC!" -o "!TMP_APK!"
        if errorlevel 1 (
            echo ERROR: Download failed.
            pause
            exit /b 1
        )
        set "APK_FILE=!TMP_APK!"
    )
)

echo Using APK: %APK_FILE%
echo.

adb start-server >nul 2>nul
set "TARGET="
for /f "skip=1 tokens=1,2" %%a in ('adb devices') do (
    if "%%b"=="device" if "!TARGET!"=="" set "TARGET=%%a"
)

if "!TARGET!"=="" (
    echo No Peloton detected over USB yet.
    echo   - Plug in a USB cable and tap 'Allow USB debugging' on the Peloton screen, OR
    echo   - Enter your Peloton's Wireless Debugging IP:PORT (e.g. 192.168.1.120:38421)
    echo.
    set /p "WIFI_ADDR=Press ENTER after plugging in USB, or type IP:PORT: "
    if not "!WIFI_ADDR!"=="" (
        adb connect !WIFI_ADDR!
        set "TARGET=!WIFI_ADDR!"
    ) else (
        for /f "skip=1 tokens=1,2" %%a in ('adb devices') do (
            if "%%b"=="device" if "!TARGET!"=="" set "TARGET=%%a"
        )
    )
)

if "!TARGET!"=="" (
    echo ERROR: Could not find an authorized Peloton device.
    pause
    exit /b 1
)

echo Connected to Peloton: !TARGET!
echo.
echo ==^> Installing CycleStudio...
adb -s !TARGET! install -r "%APK_FILE%"
if errorlevel 1 (
    echo ERROR: Install failed.
    pause
    exit /b 1
)

echo ==^> Configuring permissions...
adb -s !TARGET! shell appops set com.cyclestudio.app SYSTEM_ALERT_WINDOW allow
adb -s !TARGET! shell appops set com.cyclestudio.app WRITE_SETTINGS allow
adb -s !TARGET! shell appops set com.cyclestudio.app REQUEST_INSTALL_PACKAGES allow
adb -s !TARGET! shell pm grant com.cyclestudio.app android.permission.CAMERA
adb -s !TARGET! shell pm grant com.cyclestudio.app android.permission.ACCESS_FINE_LOCATION
adb -s !TARGET! shell settings put secure enabled_accessibility_services com.cyclestudio.app/com.cyclestudio.app.service.CycleNavAccessibilityService
adb -s !TARGET! shell settings put secure accessibility_enabled 1

echo.
set /p "SET_HOME=Set CycleStudio as the Peloton's default Home screen (reversible anytime)? [Y/n]: "
if "!SET_HOME!"=="" set "SET_HOME=Y"
if /i "!SET_HOME!"=="Y" (
    adb -s !TARGET! shell cmd package set-home-activity com.cyclestudio.app/.MainActivity
)

echo ==^> Launching CycleStudio...
adb -s !TARGET! shell am start -n com.cyclestudio.app/.MainActivity

if not "%TMP_APK%"=="" del /f /q "%TMP_APK%" >nul 2>nul

echo.
echo ========================================================
echo   ALL DONE! CycleStudio is now running on your Peloton.
echo   - Tap 'Manage / Edit Profiles' to set up your family.
echo   - Future updates install in 1 tap on the bike under
echo     Apps ^& HUD -^> Check for Updates!
echo ========================================================
pause
