@echo off
setlocal DisableDelayedExpansion
set "jar=%~dp0api2agent-cli\target\api2agent-cli-0.1.0-SNAPSHOT-exec.jar"
if exist "%jar%" goto run
echo Building API2Agent for the first run ^(JDK 25, Node.js 24 and npm required^)... 1>&2
pushd "%~dp0" || exit /b 1
call .\mvnw.cmd -q -pl api2agent-cli -am -DskipTests package 1>&2
if errorlevel 1 (
  popd
  exit /b 1
)
popd
:run
java -jar "%jar%" %*
exit /b %errorlevel%
