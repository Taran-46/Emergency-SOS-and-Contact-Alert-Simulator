@echo off
REM Self-check suite: 160 assertions, no JUnit required.
cd /d "%~dp0"

if not exist out mkdir out
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -cp "lib\h2.jar" -d out @sources.txt
if errorlevel 1 (
    del sources.txt
    exit /b 1
)
del sources.txt

set CP=out
if exist lib\h2.jar set CP=out;lib\h2.jar

java -cp "%CP%" sos.SelfTest
pause
