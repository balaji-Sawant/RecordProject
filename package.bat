@echo off
rem Builds the Windows app: dist\SystemAudioRecorder\SystemAudioRecorder.exe with its own Java
rem inside (no Java needed on the target PC), plus dist\SystemAudioRecorder-windows.zip to share.
rem Needs JDK 21 (for jpackage). The icon is packaging\app.ico (redraw: python packaging\make_icon.py).
setlocal
cd /d "%~dp0"

call "%~dp0build.bat" || exit /b 1
if not exist target\SystemAudioRecorder.jar (echo Build failed & exit /b 1)

rem jpackage packs everything in --input, so give it a folder with only the jar
if exist target\package-input rmdir /s /q target\package-input
mkdir target\package-input
copy /y target\SystemAudioRecorder.jar target\package-input\ >nul

if exist dist\SystemAudioRecorder rmdir /s /q dist\SystemAudioRecorder
if exist dist\SystemAudioRecorder-windows.zip del /q dist\SystemAudioRecorder-windows.zip

rem modules from: jdeps --ignore-missing-deps --multi-release 21 --print-module-deps target\SystemAudioRecorder.jar
jpackage --type app-image ^
  --name SystemAudioRecorder ^
  --app-version 1.0.0 ^
  --vendor "System Audio Recorder" ^
  --description "Records the sound playing on this PC; adds audio to videos" ^
  --icon packaging\app.ico ^
  --input target\package-input ^
  --main-jar SystemAudioRecorder.jar ^
  --main-class com.systemrecorder.Main ^
  --add-modules java.base,java.desktop,java.logging,java.management,java.prefs,jdk.unsupported ^
  --jlink-options "--strip-debug --no-header-files --no-man-pages" ^
  --java-options "-Xmx1g" ^
  --dest dist || exit /b 1

powershell -NoProfile -Command "Compress-Archive -Path 'dist\SystemAudioRecorder' -DestinationPath 'dist\SystemAudioRecorder-windows.zip'" || exit /b 1
echo.
echo Built dist\SystemAudioRecorder\SystemAudioRecorder.exe
echo Share dist\SystemAudioRecorder-windows.zip (unzip anywhere, run the exe).
