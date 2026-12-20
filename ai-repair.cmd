@echo off
setlocal DisableDelayedExpansion
rem Explicit preview or apply-approved (one reviewed implementation edit).
if "%~5"=="" goto usage
set "TTP_REPAIR_MODE=%~1"
set "TTP_REPAIR_REQUEST=%~2"
set "TTP_REPAIR_REPORT=%~3"
set "TTP_REPAIR_PROPOSAL=%~4"
set "TTP_REPAIR_RECEIPT=%~5"
set "TTP_REPAIR_RESULT=%~6"
if /i "%~1"=="deterministic-preview" goto preview
if /i "%~1"=="deterministic-apply-approved" goto apply
if /i "%~1"=="preview" goto preview
if /i "%~1"=="apply-approved" goto apply
goto usage
:preview
(
 if not "%~6"=="" goto usage
 set "TTP_REPAIR_OUTPUT=%~5"
)
goto launch
:apply
(
 if "%~6"=="" goto usage
 if not "%~7"=="" goto usage
 set "TTP_REPAIR_OUTPUT=%~6"
)
:launch
if exist "%TTP_REPAIR_OUTPUT%" exit /b 2
call mvn -o -q -f "%~dp0puppy\pom.xml" -Dttp.build.base=target/ttp-headless compile exec:java -Dexec.args=headless-repair-env
powershell.exe -NoProfile -NonInteractive -Command "try { $r=Get-Content -LiteralPath $env:TTP_REPAIR_OUTPUT -Raw -ErrorAction Stop|ConvertFrom-Json -ErrorAction Stop; if($r.protocolVersion -ne 1 -or -not $r.done -or $null -eq $r.exitCode -or $r.exitCode -notin @(0,1,2,3)){exit 2};exit [int]$r.exitCode } catch {exit 2}"
exit /b %ERRORLEVEL%
:usage
echo Usage: ai-repair.cmd preview REQUEST REPORT PROPOSAL NEW-RECEIPT
echo        ai-repair.cmd apply-approved REQUEST REPORT PROPOSAL RECEIPT NEW-RESULT
exit /b 2
