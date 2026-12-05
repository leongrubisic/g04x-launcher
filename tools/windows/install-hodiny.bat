@echo off
rem  Install or update Hodiny on the clock and give it everything it needs.
rem  Usage: install-hodiny.bat Hodiny-4.0.apk [clock-ip]
rem  Without an IP it uses the USB connection.
setlocal
if "%~1"=="" (
  echo Usage: install-hodiny.bat Hodiny.apk [clock-ip]
  goto :end
)
set D=
if not "%~2"=="" (
  adb connect %~2:5555
  set D=-s %~2:5555
)
adb %D% install -r "%~1" || goto :end
adb %D% shell cmd package set-home-activity cz.mathex.hodiny/.MainActivity
adb %D% shell pm grant cz.mathex.hodiny android.permission.RECORD_AUDIO
adb %D% shell cmd notification allow_listener cz.mathex.hodiny/cz.mathex.hodiny.MediaListener
adb %D% shell appops set cz.mathex.hodiny SYSTEM_ALERT_WINDOW allow
adb %D% shell appops set cz.mathex.hodiny REQUEST_INSTALL_PACKAGES allow
adb %D% shell dumpsys deviceidle whitelist +cz.mathex.hodiny
adb %D% shell input keyevent KEYCODE_HOME
echo.
echo Done. Hodiny is the home screen.
:end
pause
