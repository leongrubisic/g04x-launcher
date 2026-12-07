@echo off
rem  Pushes new commits in this repo to GitHub (run by the "Hodiny autopush" scheduled task).
cd /d "%~dp0..\.."
git fetch -q origin
set AHEAD=0
for /f %%i in ('git rev-list --count origin/main..main') do set AHEAD=%%i
if not "%AHEAD%"=="0" git push -q origin main >> "%TEMP%\hodiny-autopush.log" 2>&1
