# Xiaomi Smart Clock X04G → LineageOS 20 → Hodiny (Windows 11)

This is the exact path that worked on a stock **X04G** (Google Assistant firmware) using a **Windows 11** PC.
Budget 2–3 hours. Every step is reversible as long as you keep the backup from step 3.

> **The clock has no battery.** Unplugging it = it reboots. Keep the cable in during setup.

## What you need

| What | Where |
|---|---|
| Micro-USB **data** cable (many are charge-only) | – |
| Python 3 (tick "Add to PATH") | https://www.python.org/downloads/ |
| Git | https://git-scm.com/downloads |
| mtkclient | https://github.com/bkerler/mtkclient |
| UsbDk 64-bit `.msi` (USB driver for mtkclient) | https://github.com/daynix/UsbDk/releases |
| Android platform tools (adb) | https://dl.google.com/android/repository/platform-tools-latest-windows.zip |
| LineageOS 20 for X04G (`boot.img`, `super.img`, `vbmeta.img`) | https://androidfilehost.com/?fid=10620683726822080854 |
| F-Droid (app store) | https://f-droid.org/F-Droid.apk |
| This repo's `tools/` folder | `simg2img.py`, `patch_vbmeta.py`, `windows/*.bat` |

About 8 GB of free disk space.

## 1. Install the tools

```bat
git clone https://github.com/bkerler/mtkclient
cd mtkclient
pip install -r requirements.txt
pip install .
```

* Install UsbDk: double-clicking the `.msi` may flash and close – run it from an **admin** terminal instead:
  `msiexec /i UsbDk_1.0.22_x64.msi`. Check with `sc query usbdk` → `RUNNING`. **Restart the PC.**
* Unzip platform tools to e.g. `C:\platform-tools` and add it to PATH:
  Start → "Edit the system environment variables" → Environment Variables → *Path* → New → `C:\platform-tools`.
  Open a **new** terminal and check `adb version`.
* If `pip` fails building wheels: install Visual Studio Build Tools → "Desktop development with C++".

Run every `python mtk.py …` command **from the `mtkclient` folder**.

## 2. BROM mode (used for every mtkclient command)

1. Unplug the clock.
2. Run the command – it waits for the device.
3. Hold **Vol+** (only Vol+) and plug the cable in. Release when the terminal reacts.

> Vol+ **and** Vol− together does something else: Android recovery ("No command").

Test:

```bat
python mtk.py printgpt --noreconnect
```

Success: `CPU: MT8167/MT8516/MT8362`, a line about bypassing security, then the partition list
(proinfo, nvram, persist, seccfg, boot, vbmeta, super, userdata …).

**Always add `--noreconnect`** on Windows – without it mtkclient fails with
`Reconnecting to stage2 … [Errno 19] No such device`.

### When mtkclient gets stuck

| Symptom | Fix |
|---|---|
| `Wrong magic`, or hangs at `DeviceClass - Trying fallback backend` | A stale session file. `del .state` in the mtkclient folder, unplug, re-plug with Vol+ |
| `USB enumeration error` | Close the terminal, open a new one (or restart the PC), try again |
| Waits forever | Different cable/port; check UsbDk is `RUNNING` |
| Log scrolls away | Add `> log.txt 2>&1` to the command and read `log.txt` |

## 3. Full backup – do not skip

`nvram`, `nvdata`, `proinfo` and `persist` hold the clock's own MAC addresses and calibration.
They exist nowhere else.

```bat
mkdir C:\x04g_backup
python mtk.py rf C:\x04g_backup\flash_full.bin --noreconnect
python mtk.py rf C:\x04g_backup\boot1.bin --parttype boot1 --noreconnect
python mtk.py rf C:\x04g_backup\boot2.bin --parttype boot2 --noreconnect
python mtk.py rl C:\x04g_backup\partitions --skip userdata --noreconnect
```

Re-plug with Vol+ before each one. Expected: `flash_full.bin` ≈ 3.7 GB, `boot1/boot2` 2 MB each,
`partitions\super.bin` ≈ 1.5 GB. Copy the folder somewhere safe (USB stick / cloud).

## 4. Unlock the bootloader

First command that writes to the clock (only the small `seccfg` partition, which you backed up):

```bat
python mtk.py da seccfg unlock --noreconnect
```

Expect `Successfully wrote seccfg.` From now on the clock shows an "orange state" warning at boot – that's normal.

## 5. Flash LineageOS (with mtkclient – fastboot doesn't work on this unit)

Getting the X04G into fastboot is unreliable (recovery only offers "Try again" / "Factory data reset",
or shows "No command" / "Error!"). Flashing straight through BROM works every time.

Unzip the LineageOS download to e.g. `C:\Users\<you>\Downloads\LineageOS20_X04G`, then prepare two files:

```bat
cd C:\Users\<you>\Downloads\LineageOS20_X04G
python <repo>\tools\simg2img.py super.img super_raw.img
python <repo>\tools\patch_vbmeta.py vbmeta.img vbmeta_patched.img
```

* `super.img` is a *sparse* image; mtkclient needs the raw one (`super_raw.img`, ~1.5 GB+).
* `vbmeta_patched.img` has verity/verification turned off (what `fastboot --disable-verity --disable-verification` would do).

Back in the `mtkclient` folder, Vol+ re-plug for each:

```bat
python mtk.py w boot,vbmeta C:\...\boot.img,C:\...\vbmeta_patched.img --noreconnect
python mtk.py w super C:\...\super_raw.img --noreconnect
python mtk.py e userdata,metadata,cache --noreconnect
```

`super` takes a while (100 %). If the erase hangs at `Trying fallback backend`, `del .state` and run it again –
or skip it: the first boot will offer to fix it.

### First boot

Unplug and plug in normally. If it says **"Can't load Android system. Your data may be corrupt"**, choose
**Try again** – it then boots. The first start takes 5–10 minutes (a white box on black is the boot animation).

## 6. ADB (USB, then Wi-Fi)

1. Settings → About → tap **Build number** 7×.
2. Settings → System → Developer options → **USB debugging** on. Also turn on **Rooted debugging**.
3. Settings → Security → Screen lock → **None**.

```bat
adb devices        :: shows a serial number
adb shell getprop ro.product.cpu.abilist     :: armeabi-v7a,armeabi → 32-bit only
```

Developer options can't be scrolled with the default display size → Settings → Display → Display size → smallest
(or `adb shell wm density 160`).

### Wi-Fi ADB

```bat
adb tcpip 5555
adb shell ip addr show wlan0        :: e.g. 192.168.1.107
adb connect 192.168.1.107:5555
adb -s 192.168.1.107:5555 root
adb -s 192.168.1.107:5555 shell setprop persist.adb.tcp.port 5555
```

* The PC must be on **the same Wi-Fi**. A PC on Ethernet could ping the clock but not reach its ports
  (router isolation) – `adb connect` timed out until the PC joined the Wi-Fi.
* `persist.adb.tcp.port` keeps Wi-Fi ADB on after reboots (the clock reboots on every unplug).
* With both USB and Wi-Fi connected, add `-s 192.168.1.107:5555` to every command ("more than one device").
* `ADB Root access is disabled by system setting` → turn on **Rooted debugging**.
* Give the clock a DHCP reservation in the router so the IP never changes.

## 7. Install Hodiny

Download the latest `Hodiny-x.y.apk` from this repo's **Releases**, then:

```bat
tools\windows\install-hodiny.bat Hodiny-4.5.apk 192.168.1.107
```

It installs the app, makes it the home screen and grants: microphone, music control (notification listener),
showing the alarm over other apps, self-update. Manual equivalent:

```bat
adb install -r Hodiny-4.5.apk
adb shell cmd package set-home-activity cz.mathex.hodiny/.MainActivity
adb shell pm grant cz.mathex.hodiny android.permission.RECORD_AUDIO
adb shell cmd notification allow_listener cz.mathex.hodiny/cz.mathex.hodiny.MediaListener
adb shell appops set cz.mathex.hodiny SYSTEM_ALERT_WINDOW allow
adb shell appops set cz.mathex.hodiny REQUEST_INSTALL_PACKAGES allow
```

Updates later: ⚙ Settings → System → **Check for updates** (from GitHub Releases), or `adb install -r` again.
APKs must be signed with the same `hodiny.keystore`, otherwise Android refuses the update.

## 8. Tune Android for 1 GB RAM (optional, reversible)

```bat
tools\windows\clock-tune.bat 192.168.1.107
```

Removes the boot animation, disables ~28 unused apps, turns off animations and Wi-Fi scanning, limits cached apps,
whitelists Hodiny, pre-compiles it, sets density 160. `clock-untune.bat` undoes it.

## 9. Extras

* **F-Droid:** `adb install F-Droid.apk`.
* **Music (free):** OpenTune (YouTube Music) or Spotube from F-Droid. Spotify Connect needs Premium.
  Pick the app in ⚙ Settings → Music.
* **Better text-to-speech:** RHVoice from F-Droid, then
  `adb shell settings put secure tts_default_synth com.github.olga_yakovleva.rhvoice.android`
  (eSpeak NG alternative: `com.reecedunn.espeak`).
* **Voice assistant:** ⚙ Settings → Voice → download the offline model (~40 MB, English). Say "hey clock".
* **AI answers:** free key at console.groq.com → API Keys, paste it in the web panel (Settings → AI key).
* **Croatian holidays** are built in – no calendar file needed.
* **"Hey Google"** is not possible – Google Assistant doesn't run on this ROM.

## Web panel from anywhere (Tailscale)

The panel (`:8080`) is only on your home network. Tailscale makes it reachable from your phone anywhere,
without opening anything on the router.

1. On the clock: install **Tailscale** from F-Droid (or `adb install` its APK).
2. Open it and sign in. If the login page can't open (the clock has no browser after `clock-tune.bat`),
   use ⋮ → **Use an auth key** with a key from login.tailscale.com → Settings → Keys, or temporarily
   `adb shell pm enable org.lineageos.jelly`.
3. Keep it connected after every reboot (the clock reboots when unplugged):
   Android Settings → Network & internet → VPN → Tailscale → ⚙ → **Always-on VPN** on, and
   `adb shell dumpsys deviceidle whitelist +com.tailscale.ipn`.
4. ⚙ Settings → System on the clock now shows "Anywhere (Tailscale): http://100.x.y.z:8080".
   With MagicDNS you can also use `http://<clock-name>:8080`.
5. Set a real **panel password** there (8+ characters, letters too).
6. On the phone: open the address → browser menu → **Add to Home screen**.

## Restore stock firmware

Vol+ re-plug for each:

```bat
python mtk.py wf C:\x04g_backup\flash_full.bin --noreconnect
python mtk.py wf C:\x04g_backup\boot1.bin --parttype boot1 --noreconnect
python mtk.py wf C:\x04g_backup\boot2.bin --parttype boot2 --noreconnect
python mtk.py reset --noreconnect
```

## Sources

* [mathexresources/g04x-launcher](https://github.com/mathexresources/g04x-launcher) – the original Hodiny and Linux walkthrough
* [bkerler/mtkclient](https://github.com/bkerler/mtkclient)
* [Informatic/xiaomi-x04g-research](https://github.com/Informatic/xiaomi-x04g-research)
* [View Assist: Xiaomi Smart Clock](https://dinki.github.io/View-Assist/docs/supported-devices/android-devices/xiaomi-smart-clock)
