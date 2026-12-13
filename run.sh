#!/usr/bin/env bash
# Compile and run the Emergency SOS simulator on Linux / macOS.
set -e
cd "$(dirname "$0")"

if ! command -v javac >/dev/null 2>&1; then
    echo "Java not found. Install a JDK 17 or newer." >&2
    exit 1
fi

mkdir -p out

# lib/h2.jar supplies the embedded JDBC driver used by --jdbc and --advanced.
CP_JAR=""
RUN_CP="out"
if [ -f lib/h2.jar ]; then
    CP_JAR="lib/h2.jar"
    RUN_CP="out:lib/h2.jar"
fi

echo "Compiling..."
find src -name '*.java' > sources.txt
javac -encoding UTF-8 ${CP_JAR:+-cp "$CP_JAR"} -d out @sources.txt
rm -f sources.txt

echo "Running..."
java -cp "$RUN_CP" sos.Main "$@"
