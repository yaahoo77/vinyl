#!/bin/bash
# Użycie: coretest.sh audio|spotify|session|all   Kompiluje kontrakty + podany pakiet i uruchamia jego testy JUnit4.
set -euo pipefail
P=$(cd "$(dirname "$0")/.." && pwd)/core/src; L=/opt/gradle/lib; S=${1:-all}; O=/tmp/coretest-$S
KC=$(ls $L/kotlin-compiler-embeddable-*.jar $L/kotlin-stdlib-*.jar $L/kotlin-script-runtime-*.jar $L/kotlin-reflect-*.jar $L/kotlin-daemon-embeddable-*.jar $L/kotlinx-coroutines-core-jvm-*.jar $L/trove4j-*.jar $L/annotations-*.jar | tr '\n' ':')
CP=$(ls $L/kotlin-stdlib-*.jar $L/kotlinx-coroutines-core-jvm-*.jar $L/kotlinx-serialization-core-jvm-*.jar $L/kotlinx-serialization-json-jvm-*.jar $L/junit-4*.jar $L/hamcrest-core-*.jar | tr '\n' ':')
if [ "$S" = all ]; then SRC=$(find $P -name '*.kt'); T=$P/test/kotlin
else SRC=$(find $P/main/kotlin/pl/winyl/core -maxdepth 1 -name '*.kt'; find $P/*/kotlin/pl/winyl/core/$S -name '*.kt'); T=$P/test/kotlin/pl/winyl/core/$S; fi
rm -rf $O; mkdir -p $O
java -Xmx1500m -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -cp "$CP" -d $O $SRC 2>&1 | grep -v '^Picked up' || true
C=$(find $T -name '*Test.kt' | sed "s#$P/test/kotlin/##; s#/#.#g; s#\.kt\$##")
[ -n "$C" ] || { echo "brak testów"; exit 0; }
java -Xmx1500m -cp "$O:$CP" org.junit.runner.JUnitCore $C 2>&1 | grep -v '^Picked up'
