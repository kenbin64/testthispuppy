@echo off
python "%~dp0sandbox\capsule.py" %*
exit /b %ERRORLEVEL%
