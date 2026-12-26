@echo off
setlocal DisableDelayedExpansion
if "%~1"=="" exit /b 2
if "%~2"=="" exit /b 2
if not "%~3"=="" exit /b 2
set "TTP_TICKET_LOG=%~1"
set "TTP_TICKET_LOG_RECEIPT=%~2"
call mvn -o -q -f "%~dp0puppy\pom.xml" -Dttp.build.base=target/ttp-ticket-logs compile exec:java -Dexec.args=ticket-log-env
exit /b %ERRORLEVEL%
