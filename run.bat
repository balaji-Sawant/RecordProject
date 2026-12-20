@echo off
rem Starts the recorder window. Build first with build.bat if target\SystemAudioRecorder.jar is missing.
if not exist "%~dp0target\SystemAudioRecorder.jar" (
  echo target\SystemAudioRecorder.jar not found. Run build.bat first.
  pause
  exit /b 1
)
start "" javaw -jar "%~dp0target\SystemAudioRecorder.jar"
