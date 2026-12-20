@echo off
rem Builds target\SystemAudioRecorder.jar. Uses mvn from PATH, else the Maven the wrapper cached.
cd /d "%~dp0"
where mvn >nul 2>nul
if %errorlevel%==0 (
  call mvn -q -B package
) else (
  call "%USERPROFILE%\.m2\wrapper\dists\apache-maven-3.9.16\56ba1f9f\bin\mvn.cmd" -q -B package
)
if %errorlevel%==0 echo Built target\SystemAudioRecorder.jar
