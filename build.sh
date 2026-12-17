#!/bin/zsh
# Build Clamy.jar with Java 27 (no downloads, no dependencies)
set -e
cd "$(dirname "$0")"
JAVA=$(/usr/libexec/java_home -v 27 2>/dev/null || echo "")
if [[ -n "$JAVA" ]]; then export JAVA_HOME="$JAVA"; export PATH="$JAVA/bin:$PATH"; fi
echo "Java: $(java -version 2>&1 | head -1)"
rm -rf out
mkdir -p out
javac -Xlint:all,-serial -d out src/*.java
jar --create --file Clamy.jar --main-class ClamyApp -C out .
echo "Built Clamy.jar OK — run ./run.sh"
