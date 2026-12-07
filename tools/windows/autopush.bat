@echo off
rem  Pushes new commits in this repo to GitHub (run by the "Hodiny autopush" scheduled task).
cd /d "%~dp0..\.."
set LOG=%TEMP%\hodiny-autopush.log
echo [%date% %time%] check >> "%LOG%"
git fetch -q origin >> "%LOG%" 2>&1
set AHEAD=0
for /f %%i in ('git rev-list --count origin/main..main 2^>nul') do set AHEAD=%%i
echo   ahead: %AHEAD% >> "%LOG%"
if not "%AHEAD%"=="0" git push origin main >> "%LOG%" 2>&1
