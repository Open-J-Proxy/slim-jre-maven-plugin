#!/usr/bin/env bash
# Usage: benchmarks/benchmark.sh [output-directory]
# Requires Maven, a JDK 17+ with jmods, and GNU date/readlink. JAVA_HOME selects
# the JDK used for both images and Maven. Logs and results go under the output
# directory (default: benchmarks/results). Use distinct output directories for
# concurrent runs. Maven uses a private repository, initially seeded from ~/.m2.
# This deliberately uses no application dependencies, not a Spring Boot app.
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)
if [[ $# -gt 1 ]]; then
  echo "Usage: $0 [output-directory]" >&2
  exit 2
fi

for command in java javac jar jlink mvn date du; do
  command -v "$command" >/dev/null || { echo "Missing command: $command" >&2; exit 1; }
done
if [[ -z "${JAVA_HOME:-}" ]]; then
  JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")
fi
JAVA_HOME=$(cd "$JAVA_HOME" && pwd -P)
export JAVA_HOME
for command in java javac jar jlink jdeps; do
  [[ -x "$JAVA_HOME/bin/$command" ]] || { echo "Missing $JAVA_HOME/bin/$command" >&2; exit 1; }
done

OUT=$(realpath -m -- "${1:-$ROOT/benchmarks/results}")
case "$OUT" in
  "$ROOT"/*) ;;
  *) echo "Output directory must be inside the repository." >&2; exit 1 ;;
esac
mkdir -p "$OUT"
if [[ "$OUT" == *[[:space:]]* ]]; then
  echo "Output path must not contain whitespace (Maven JVM options use this path)." >&2
  exit 1
fi
WORK="$OUT/work"
if [[ -L "$WORK" ]] || { [[ -d "$WORK" && ! -f "$WORK/.benchmark-work" ]] && [[ -n "$(ls -A "$WORK")" ]]; }; then
  echo "Refusing to overwrite an existing non-benchmark work directory: $WORK" >&2
  exit 1
fi
mkdir -p "$WORK" "$OUT/tmp"
touch "$WORK/.benchmark-work"
export TMPDIR="$OUT/tmp"
export MAVEN_OPTS="${MAVEN_OPTS:-} -Djava.io.tmpdir=$OUT/tmp"

# Only remove paths created by this script, never the output directory itself.
rm -rf "$WORK/app" "$WORK/full-jre" "$WORK/plugin"
mkdir -p "$WORK/app/src" "$WORK/app/target/classes" "$WORK/plugin"
cp "$ROOT/pom.xml" "$WORK/plugin/pom.xml"
cp -R "$ROOT/src" "$WORK/plugin/src"
if [[ ! -d "$OUT/maven-repository" ]]; then
  mkdir -p "$OUT/maven-repository"
  if [[ -d "$HOME/.m2/repository" ]]; then
    cp -R "$HOME/.m2/repository/." "$OUT/maven-repository/"
  fi
fi

cat > "$WORK/app/src/BenchmarkApp.java" <<'JAVA'
import java.net.http.HttpClient;
import java.sql.DriverManager;
import java.util.logging.Logger;
import javax.xml.parsers.DocumentBuilderFactory;

public class BenchmarkApp {
    public static void main(String[] args) throws Exception {
        Logger.getLogger("benchmark");
        DriverManager.getDrivers();
        HttpClient.newHttpClient();
        DocumentBuilderFactory.newInstance().newDocumentBuilder();
        System.out.println("benchmark application started");
    }
}
JAVA

cat > "$WORK/app/pom.xml" <<'XML'
<project xmlns="http://maven.apache.org/POM/4.0.0" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
  <modelVersion>4.0.0</modelVersion>
  <groupId>benchmark</groupId>
  <artifactId>benchmark-app</artifactId>
  <version>1.0</version>
  <build>
    <plugins>
      <plugin>
        <groupId>org.openjproxy</groupId>
        <artifactId>slim-jre-maven-plugin</artifactId>
        <version>0.1.0-SNAPSHOT</version>
        <configuration>
          <jdkHome>${env.JAVA_HOME}</jdkHome>
          <artifact>${project.build.directory}/benchmark-app-1.0.jar</artifact>
          <cacheEnabled>true</cacheEnabled>
          <failOnMissingDependencies>true</failOnMissingDependencies>
          <compression>0</compression>
        </configuration>
      </plugin>
    </plugins>
  </build>
</project>
XML

"$JAVA_HOME/bin/javac" -d "$WORK/app/target/classes" "$WORK/app/src/BenchmarkApp.java"
"$JAVA_HOME/bin/jar" --create --file "$WORK/app/target/benchmark-app-1.0.jar" -C "$WORK/app/target/classes" .

echo "Installing the plugin from a source copy into the benchmark Maven repository (not included in timings)..."
mvn -B -ntp -Dmaven.repo.local="$OUT/maven-repository" -f "$WORK/plugin/pom.xml" -Dmaven.test.skip=true install >"$OUT/plugin-install.log" 2>&1 || {
  cat "$OUT/plugin-install.log" >&2
  exit 1
}

elapsed_ms() {
  echo $(( ($(date +%s%N) - $1) / 1000000 ))
}

echo "Building slim runtime..."
start=$(date +%s%N)
mvn -B -ntp -Dmaven.repo.local="$OUT/maven-repository" -f "$WORK/app/pom.xml" org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:runtime >"$OUT/slim-build.log" 2>&1 || {
  cat "$OUT/slim-build.log" >&2
  exit 1
}
slim_ms=$(elapsed_ms "$start")

echo "Repeating the plugin invocation with its cache enabled..."
start=$(date +%s%N)
mvn -B -ntp -Dmaven.repo.local="$OUT/maven-repository" -f "$WORK/app/pom.xml" org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT:runtime >"$OUT/slim-cached.log" 2>&1 || {
  cat "$OUT/slim-cached.log" >&2
  exit 1
}
cached_ms=$(elapsed_ms "$start")
if ! grep -q 'Slim JRE cache hit:' "$OUT/slim-cached.log"; then
  echo "The repeated invocation did not report a cache hit; see $OUT/slim-cached.log" >&2
  exit 1
fi

echo "Building full runtime from the same JDK..."
start=$(date +%s%N)
"$JAVA_HOME/bin/jlink" --module-path "$JAVA_HOME/jmods" --add-modules ALL-MODULE-PATH \
  --strip-debug --no-header-files --no-man-pages --compress=0 --output "$WORK/full-jre" >"$OUT/full-build.log" 2>&1 || {
  cat "$OUT/full-build.log" >&2
  exit 1
}
full_ms=$(elapsed_ms "$start")

SLIM="$WORK/app/target/slim-jre"
FULL="$WORK/full-jre"
APP="$WORK/app/target/benchmark-app-1.0.jar"
for runtime in "$SLIM" "$FULL"; do
  [[ -x "$runtime/bin/java" ]] || { echo "Missing runtime: $runtime" >&2; exit 1; }
  "$runtime/bin/java" --list-modules >"$OUT/$(basename "$runtime")-modules.txt"
done

measure_startup() {
  local runtime=$1 label=$2 i start duration total=0 result
  echo "$label app startup samples (ms):"
  for ((i=1; i<=5; i++)); do
    start=$(date +%s%N)
    result=$("$runtime/bin/java" -cp "$APP" BenchmarkApp)
    duration=$(elapsed_ms "$start")
    [[ "$result" == "benchmark application started" ]] || { echo "Unexpected application output: $result" >&2; exit 1; }
    echo "  $i: $duration"
    total=$((total + duration))
  done
  echo "  mean: $((total / 5))"
}

{
  echo "JDK: $("$JAVA_HOME/bin/java" -version 2>&1 | head -n 1)"
  echo "JDK home: $JAVA_HOME"
  echo "Host: $(uname -sm)"
  echo "Both images use --strip-debug --no-header-files --no-man-pages --compress=0."
  echo "Full image: jlink --module-path \$JAVA_HOME/jmods --add-modules ALL-MODULE-PATH"
  echo "Image size (KiB, du -sk): slim=$(du -sk "$SLIM" | cut -f1), full=$(du -sk "$FULL" | cut -f1)"
  echo "Modules: slim=$(wc -l < "$OUT/slim-jre-modules.txt"), full=$(wc -l < "$OUT/full-jre-modules.txt")"
  echo "Build wall time (ms): slim Maven goal=$slim_ms, cached Maven goal=$cached_ms, full jlink=$full_ms"
  echo "The Maven timings include Maven startup and analysis; the full timing is jlink only."
  echo "Startup timings include JVM process launch and application initialization; no warmup or statistical controls."
  measure_startup "$SLIM" slim
  measure_startup "$FULL" full
  echo "This synthetic JDK-only application is not representative of Spring Boot or other dependency-heavy applications."
  echo "Logs and module lists: $OUT"
} | tee "$OUT/results.txt"
