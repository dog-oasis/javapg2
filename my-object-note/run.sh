#!/bin/sh
set -eu

cd "$(dirname "$0")"
if [ ! -f lib/sqlite-jdbc-3.54.1.0.jar ]; then
    echo 'Missing lib/sqlite-jdbc-3.54.1.0.jar. See lib/README.txt.' >&2
    exit 1
fi
mkdir -p build
# Quote paths for folders containing spaces (including the school's Mac folders).
find src/main/java -name '*.java' -exec printf '"%s"\n' {} \; > build/sources.list
javac --release 11 --add-modules jdk.httpserver -encoding UTF-8 -cp 'lib/*' -d build @build/sources.list
cp -R src/main/resources/. build/

PORT=${1:-8091}
java --add-modules jdk.httpserver -cp 'build:lib/*' myobjectnote.Main "$PORT"
