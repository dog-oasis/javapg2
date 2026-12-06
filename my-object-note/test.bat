@echo off
setlocal DisableDelayedExpansion
cd /d "%~dp0"
if not exist build mkdir build
if exist build\test-sources.list del /q build\test-sources.list
for /R src %%f in (*.java) do (
    set "source=%%f"
    setlocal EnableDelayedExpansion
    echo "!source:\=/!" >> build\test-sources.list
    endlocal
)
javac --release 11 --add-modules jdk.httpserver -encoding UTF-8 -cp "lib/*" -d build @build\test-sources.list
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.SaveFailureTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookMigrationTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.SqliteNotebookRepositoryTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookBlocksTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookTrashTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookBlockTrashTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookDocumentsTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookPlannerTest
if errorlevel 1 exit /b 1
java -cp "build;lib/*" myobjectnote.data.NotebookAppearanceTest
if errorlevel 1 exit /b 1
java --add-modules jdk.httpserver -cp "build;lib/*" myobjectnote.data.NotebookHttpTest
exit /b %errorlevel%
