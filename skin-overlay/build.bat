@echo off
setlocal
cd /d "%~dp0"

java -version >nul 2>&1 || (
  echo Java was not found. Install "Temurin JDK 21" from https://adoptium.net and run this again.
  pause
  exit /b 1
)

set GRADLE_VER=9.2.0
if not exist "gradle-%GRADLE_VER%\bin\gradle.bat" (
  echo Downloading Gradle %GRADLE_VER% ...
  powershell -NoProfile -Command "[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest https://services.gradle.org/distributions/gradle-%GRADLE_VER%-bin.zip -OutFile gradle.zip; Expand-Archive gradle.zip -DestinationPath . -Force; Remove-Item gradle.zip"
)

call "gradle-%GRADLE_VER%\bin\gradle.bat" build
echo.
echo If it says BUILD SUCCESSFUL, your mod is in the build\libs folder.
echo Use the file named skin-overlay-1.0.0.jar (NOT the one ending in -sources).
pause
