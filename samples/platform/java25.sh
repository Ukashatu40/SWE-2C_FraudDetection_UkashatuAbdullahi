# Sourced by the scripts here. Sets JAVA to a Java 25 runtime, the version the modules are compiled for.
is25() { [ -x "$1" ] && "$1" -version 2>&1 | grep -q 'version "25'; }
JAVA="${JAVA_HOME:-/none}/bin/java"
is25 "$JAVA" || JAVA=$(command -v java || true)
is25 "$JAVA" || JAVA="$(/usr/libexec/java_home -v 25 2>/dev/null || echo /none)/bin/java"
is25 "$JAVA" || { echo "Java 25 not found. Set JAVA_HOME." >&2; exit 1; }
