@echo off
REM Self-check suite: 60 assertions, no JUnit required.
cd /d "%~dp0"

if not exist out mkdir out
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -d out @sources.txt
if errorlevel 1 (
    del sources.txt
    exit /b 1
)
del sources.txt

java -cp out sos.SelfTest
pause
