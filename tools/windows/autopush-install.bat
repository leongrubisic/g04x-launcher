@echo off
rem  One-time: check for new Hodiny commits every 5 minutes and push them to GitHub.
rem  Remove with: schtasks /Delete /TN "Hodiny autopush" /F
schtasks /Create /TN "Hodiny autopush" /SC MINUTE /MO 5 /TR "wscript.exe \"%~dp0autopush.vbs\"" /F
echo.
echo Done. New commits are pushed within 5 minutes (log: %%TEMP%%\hodiny-autopush.log).
pause
