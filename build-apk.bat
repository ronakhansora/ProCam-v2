@echo off
echo === Building Pro Cam v2.0 Android APK ===
if exist gradlew.bat (
    call gradlew.bat assembleDebug
) else (
    where gradle >nul 2>nul
    if %errorlevel%==0 (
        gradle assembleDebug
    ) else (
        echo Gradle not found. Open this folder in Android Studio and click Build - Build APK(s).
        pause
        exit /b 1
    )
)
if exist app\build\outputs\apk\debug\app-debug.apk (
    copy /Y app\build\outputs\apk\debug\app-debug.apk ProCam-v2.0.apk >nul
    echo SUCCESS! Installable APK ready at: ProCam-v2.0.apk
)
pause
