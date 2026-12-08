@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"

if "%JAVA_HOME%"=="" goto nojava
if not exist "%JAVA_HOME%\bin\javac.exe" goto nojava

if not exist run-server\mods mkdir run-server\mods
if not exist run-server\mods\rs.jar copy /y libs\refinedstorage-neoforge-2.0.9.jar run-server\mods\rs.jar >nul
if not exist run-server\eula.txt echo eula=true> run-server\eula.txt

echo [dev] build
call gradlew.bat build -q
if errorlevel 1 goto buildfail

echo [dev] run server with Refined Storage - press Ctrl+C to stop
call gradlew.bat runServer
goto end

:nojava
echo [dev] FATAL: JDK 21 not found. Set JAVA_HOME to a JDK 21 installation.
exit /b 1

:buildfail
echo [dev] BUILD FAILED - see output above
exit /b 1

:end
endlocal
