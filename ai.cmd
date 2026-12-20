@echo off
setlocal DisableDelayedExpansion
rem Request and result are local absolute JSON file paths. Result must not exist.
if "%~1"=="" goto usage
if "%~2"=="" goto usage
if not "%~3"=="" goto usage
if exist "%~2" (
  echo Result already exists. Choose a new result file.
  exit /b 2
)
set "TTP_HEADLESS_REQUEST=%~1"
set "TTP_HEADLESS_RESULT=%~2"
call mvn -o -q -f "%~dp0puppy\pom.xml" -Dttp.build.base=target/ttp-headless compile exec:java -Dexec.args=headless-env
rem Maven maps some nonzero process exits to 1; use the fresh structured receipt.
powershell.exe -NoProfile -NonInteractive -Command "try { $r = Get-Content -LiteralPath $env:TTP_HEADLESS_RESULT -Raw -ErrorAction Stop | ConvertFrom-Json -ErrorAction Stop; if ($r.protocolVersion -ne 1 -or -not $r.done -or $null -eq $r.exitCode -or $r.exitCode -notin @(0,1,2,3)) { exit 2 }; exit [int]$r.exitCode } catch { exit 2 }"
exit /b %ERRORLEVEL%
:usage
echo Usage: ai.cmd "C:\path\request.json" "C:\path\new-result.json"
exit /b 2
