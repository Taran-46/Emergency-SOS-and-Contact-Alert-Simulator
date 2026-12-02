@echo off
REM Compile and run the Emergency SOS simulator on Windows.
cd /d "%~dp0"

where javac >nul 2>nul
if errorlevel 1 (
    echo Java not found. Install a JDK 17 or newer and make sure javac is on PATH.
    pause
    exit /b 1
)

if not exist out mkdir out

echo Compiling...
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -d out @sources.txt
if errorlevel 1 (
    del sources.txt
    echo.
    echo Compilation failed.
    pause
    exit /b 1
)
del sources.txt

echo Running...
java -cp out sos.Main %*
pause
