@echo off
rem Builds Sky Lyrics. Needs JDK 25 or newer to run the build (Loom 1.18 needs it); the jar itself runs on Java 21, like Minecraft 1.21.11.
rem Usage: build.bat          -^> build\libs\skylyrics-^<version^>.jar (with MP3 support)
rem        build.bat nomp3    -^> without the bundled JLayer MP3 decoder
rem        build.bat test     -^> run the tests only
cd /d "%~dp0"
if /i "%1"=="nomp3" (
  call gradlew.bat clean build -Pwith_mp3=false
) else if /i "%1"=="test" (
  call gradlew.bat test
) else (
  call gradlew.bat clean build
)
if errorlevel 1 (
  echo Build failed.
  exit /b 1
)
echo.
echo Done. The mod jar is in build\libs\ (use the one without -sources).
