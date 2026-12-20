@echo off
python "%~dp0sandbox\lint_local.py" %*
exit /b %ERRORLEVEL%
