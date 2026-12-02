#!/usr/bin/env bash
# Compile and run the Emergency SOS simulator on Linux / macOS.
set -e
cd "$(dirname "$0")"

if ! command -v javac >/dev/null 2>&1; then
    echo "Java not found. Install a JDK 17 or newer." >&2
    exit 1
fi

mkdir -p out
echo "Compiling..."
find src -name '*.java' > sources.txt
javac -encoding UTF-8 -d out @sources.txt
rm -f sources.txt

echo "Running..."
java -cp out sos.Main "$@"
