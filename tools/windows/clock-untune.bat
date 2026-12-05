@echo off
rem  Undo clock-tune.bat (Xiaomi Smart Clock X04G, LineageOS 20)
setlocal
set IP=192.168.1.107
if not "%~1"=="" set IP=%~1
set D=-s %IP%:5555

adb connect %IP%:5555
adb %D% root
timeout /t 4 /nobreak >nul
adb connect %IP%:5555

echo === Boot animation back
adb %D% shell rm -f /data/local.prop

echo === Apps back on
for %%P in (
  org.lineageos.recorder org.lineageos.eleven org.lineageos.etar org.lineageos.jelly org.lineageos.aperture
  org.lineageos.updater org.lineageos.audiofx com.android.camera2 com.android.gallery3d com.android.egg
  com.android.dreams.phototable com.android.dreams.basic com.stevesoltys.seedvault com.android.bips
  com.android.printspooler com.android.nfc com.android.stk com.android.cellbroadcastreceiver
  com.android.calculator2 com.android.wallpaper.livepicker com.android.deskclock com.android.email
  com.android.dialer com.android.messaging com.android.contacts com.android.calendar
  com.android.wallpaperbackup com.android.musicfx
) do (
  adb %D% shell pm enable %%P >nul 2>&1 && echo   on: %%P
)

echo === Animations, scanning, memory and screen size back to default
adb %D% shell settings put global window_animation_scale 1
adb %D% shell settings put global transition_animation_scale 1
adb %D% shell settings put global animator_duration_scale 1
adb %D% shell settings put global wifi_scan_always_enabled 1
adb %D% shell device_config delete activity_manager max_cached_processes
adb %D% shell wm density reset
adb %D% shell settings put system font_scale 1.0

echo === ADB over Wi-Fi after reboot: left ON. To turn it off:
echo     adb %D% shell setprop persist.adb.tcp.port ""

adb %D% reboot
pause
