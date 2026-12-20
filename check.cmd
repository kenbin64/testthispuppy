@echo off
setlocal DisableDelayedExpansion
rem Pass argument boundaries separately; Maven's exec.args is a single string.
set "TTP_CHECK_ARGC=0"
:puppy_arg
if "%~1"=="" goto puppy_run
set "TTP_CHECK_ARG_%TTP_CHECK_ARGC%=%~1"
set /a TTP_CHECK_ARGC+=1 >nul
shift /1
goto puppy_arg
:puppy_run
call mvn -q -f "%~dp0puppy\pom.xml" -Dttp.build.base=target/ttp-check compile exec:java -Dexec.args=check-argv
exit /b %ERRORLEVEL%
