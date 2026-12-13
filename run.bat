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

REM lib\h2.jar supplies the embedded JDBC driver for --jdbc and --advanced.
set CP=out
if exist lib\h2.jar set CP=out;lib\h2.jar

echo Compiling...
dir /s /b src\*.java > sources.txt
javac -encoding UTF-8 -cp "lib\h2.jar" -d out @sources.txt
if errorlevel 1 (
    del sources.txt
    echo.
    echo Compilation failed.
    pause
    exit /b 1
)
del sources.txt

echo Running...
java -cp "%CP%" sos.Main %*
pause
