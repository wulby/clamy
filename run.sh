#!/bin/zsh
# Launch Clamy (double-clickable-friendly on macOS)
cd "$(dirname "$0")"
JAVA=$(/usr/libexec/java_home -v 27 2>/dev/null || echo "")
if [[ -n "$JAVA" ]]; then export JAVA_HOME="$JAVA"; export PATH="$JAVA/bin:$PATH"; fi
if [[ ! -f Clamy.jar ]]; then ./build.sh; fi
exec java -jar Clamy.jar "$@"
