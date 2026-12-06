#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build
find src/main/java src/test/java -name '*.java' -exec printf '"%s"\n' {} \; > build/test-sources.list
javac --release 11 --add-modules jdk.httpserver -encoding UTF-8 -cp 'lib/*' -d build @build/test-sources.list
java -cp 'build:lib/*' myobjectnote.SaveFailureTest
java -cp 'build:lib/*' myobjectnote.data.NotebookMigrationTest
java -cp 'build:lib/*' myobjectnote.data.SqliteNotebookRepositoryTest
java -cp 'build:lib/*' myobjectnote.data.NotebookBlocksTest
java -cp 'build:lib/*' myobjectnote.data.NotebookTrashTest
java -cp "build:lib/*" myobjectnote.data.NotebookBlockTrashTest
java -cp "build:lib/*" myobjectnote.data.NotebookDocumentsTest
java -cp "build:lib/*" myobjectnote.data.NotebookPlannerTest
java -cp "build:lib/*" myobjectnote.data.NotebookAppearanceTest
java --add-modules jdk.httpserver -cp 'build:lib/*' myobjectnote.data.NotebookHttpTest
