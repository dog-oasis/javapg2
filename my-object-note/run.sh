#!/bin/sh
set -eu

cd "$(dirname "$0")"
mkdir -p build
find src/main/java -name '*.java' -print > build/sources.list
javac --add-modules jdk.httpserver -encoding UTF-8 -d build @build/sources.list
cp -R src/main/resources/. build/

PORT=${1:-8091}
java --add-modules jdk.httpserver -cp build myobjectnote.Main "$PORT"
