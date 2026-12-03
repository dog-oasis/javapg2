@echo off
setlocal
cd /d "%~dp0"
if not exist build mkdir build
if exist build\sources.list del /q build\sources.list
for /R src\main\java %%f in (*.java) do echo "%%f" >> build\sources.list
javac --add-modules jdk.httpserver -encoding UTF-8 -d build @build\sources.list
if errorlevel 1 exit /b 1
if not exist build\public mkdir build\public
xcopy /E /I /Y src\main\resources\public build\public >nul
set "PORT=%~1"
if "%PORT%"=="" set "PORT=8091"
java --add-modules jdk.httpserver -cp build myobjectnote.Main %PORT%
