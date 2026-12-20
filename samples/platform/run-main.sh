# Sourced by the scripts here. run_main <module> <main class> <arguments...> runs a class of a built module.
. ./java25.sh
run_main() {
  local module=$1 main=$2 cp
  shift 2
  cp=$(mktemp)
  mvn -q -B -pl "$module" dependency:build-classpath -Dmdep.outputFile="$cp" 2>/dev/null
  "$JAVA" --enable-native-access=ALL-UNNAMED -cp "$module/target/classes:$(cat "$cp")" "$main" "$@"
  rm -f "$cp"
}
