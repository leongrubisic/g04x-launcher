@echo off
rem ==========================================================================
rem  Xiaomi Smart Clock (X04G, LineageOS 20) - tuning for Hodiny
rem  Everything here can be undone with clock-untune.bat.
rem  Needs: "Rooted debugging" ON in Developer options, clock on the same Wi-Fi.
rem  Usage: clock-tune.bat [clock-ip]   (default 192.168.1.107)
rem ==========================================================================
setlocal
set IP=192.168.1.107
if not "%~1"=="" set IP=%~1
set D=-s %IP%:5555

echo.
echo === 1. Connecting to the clock at %IP% ...
adb connect %IP%:5555
adb %D% root
timeout /t 4 /nobreak >nul
adb connect %IP%:5555
adb %D% shell id | find "uid=0" >nul
if errorlevel 1 (
  echo.
  echo  Could not get root. Turn on Settings ^> Developer options ^> Rooted debugging, then run this again.
  goto :end
)

echo.
echo === 2. Keep ADB over Wi-Fi on after every reboot
adb %D% shell setprop persist.adb.tcp.port 5555

echo.
echo === 3. Remove the boot animation (the white box)
rem  /data/local.prop is read at boot on this build; the screen stays dark until Hodiny appears.
adb %D% shell "echo debug.sf.nobootanimation=1 > /data/local.prop && chmod 644 /data/local.prop"

echo.
echo === 4. Turn off unused apps (reversible)
for %%P in (
  org.lineageos.recorder org.lineageos.eleven org.lineageos.etar org.lineageos.jelly org.lineageos.aperture
  org.lineageos.updater org.lineageos.audiofx com.android.camera2 com.android.gallery3d com.android.egg
  com.android.dreams.phototable com.android.dreams.basic com.stevesoltys.seedvault com.android.bips
  com.android.printspooler com.android.nfc com.android.stk com.android.cellbroadcastreceiver
  com.android.calculator2 com.android.wallpaper.livepicker com.android.deskclock com.android.email
  com.android.dialer com.android.messaging com.android.contacts com.android.calendar
  com.android.wallpaperbackup com.android.musicfx
) do (
  adb %D% shell pm disable-user --user 0 %%P >nul 2>&1 && echo   off: %%P
)

echo.
echo === 5. No animations, quieter background
adb %D% shell settings put global window_animation_scale 0
adb %D% shell settings put global transition_animation_scale 0
adb %D% shell settings put global animator_duration_scale 0
adb %D% shell settings put global wifi_scan_always_enabled 0
adb %D% shell settings put global ble_scan_always_enabled 0
adb %D% shell settings put global stay_on_while_plugged_in 7
adb %D% shell settings put secure screensaver_enabled 0
rem  keep fewer apps cached in the 1 GB of RAM, so Hodiny and the speech model have room
adb %D% shell device_config put activity_manager max_cached_processes 12

echo.
echo === 6. Keep Hodiny running and fast
adb %D% shell dumpsys deviceidle whitelist +cz.mathex.hodiny
adb %D% shell cmd appops set cz.mathex.hodiny RUN_IN_BACKGROUND allow
adb %D% shell pm grant cz.mathex.hodiny android.permission.RECORD_AUDIO
rem  music control (now playing card, voice "next song"), alarm over other apps, self-update
adb %D% shell cmd notification allow_listener cz.mathex.hodiny/cz.mathex.hodiny.MediaListener
adb %D% shell appops set cz.mathex.hodiny SYSTEM_ALERT_WINDOW allow
adb %D% shell appops set cz.mathex.hodiny REQUEST_INSTALL_PACKAGES allow
adb %D% shell cmd package set-home-activity cz.mathex.hodiny/.MainActivity
echo   Pre-compiling Hodiny (about a minute) ...
adb %D% shell cmd package compile -m speed -f cz.mathex.hodiny

echo.
echo === 7. Optimise all apps now (instead of slowly in the background; a few minutes)
adb %D% shell cmd package bg-dexopt-job

echo.
echo === 8. Smaller Android settings screens (so they fit and scroll)
rem  Hodiny sizes itself to the screen and is not affected.
adb %D% shell wm density 160
adb %D% shell settings put system font_scale 0.9

echo.
echo === Done. Rebooting the clock ...
adb %D% reboot
echo  After it starts, reconnect with:  adb connect %IP%:5555

:end
echo.
pause
