@echo off
setlocal
set APP_HOME=%~dp0
if exist "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" (
    java -jar "%APP_HOME%gradle\wrapper\gradle-wrapper.jar" %*
    exit /b %ERRORLEVEL%
)
where gradle >nul 2>nul
if %ERRORLEVEL% EQU 0 (
    gradle -p "%APP_HOME%" %*
    exit /b %ERRORLEVEL%
)
echo Gradle wrapper JAR is missing and no system Gradle was found.
echo Open this project in Android Studio or regenerate the wrapper with: gradle wrapper --gradle-version 8.7
exit /b 1
