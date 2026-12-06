# Hodiny for the Xiaomi Smart Clock (X04G)

A custom home-screen app that turns the **Xiaomi Mi Smart Clock (X04G)**, running LineageOS 20, into a Google-free
bedside clock: alarms, weather, calendars, radio, music controls, an offline voice assistant and a web control panel.

Fork of [mathexresources/g04x-launcher](https://github.com/mathexresources/g04x-launcher) ("Hodiny", Czech).
This version is in English with Croatian defaults (Makarska weather, DHMZ, Croatian holidays and radio).

> ⚠️ Vibe-coded with an AI assistant (Claude) and tested on two devices. Read the code before you trust it with your morning alarm.

**New to the clock? → [docs/INSTALL.md](docs/INSTALL.md)**: backup, unlock, flash LineageOS and install Hodiny from a Windows PC.

## Features

**Home screen** (swipe left/right between pages)
- Clock, date, name day, next alarm with countdown, weather, now-playing card, dock: alarms · ♪ music app · radio · apps · settings.
- **Calendar page**: month grid with tappable days, multiple iCal calendars (one colour each), Croatian holidays in red; or a list view.
- **Weather page**: current conditions, 7 day cards (morning/afternoon/evening, rain, wind, UV), tap a day for 3-hour detail.
  Sources: **DHMZ** (default, nearest station within 60 km), Open-Meteo or wttr.in.
- **Weather warnings**: official DHMZ yellow/orange/red warnings (via MeteoAlarm) on standby, home and weather page.
- **Sea and wind**: waves, sea temperature and wind by its Adriatic name (bura, jugo, maestral…); strong gusts show on standby.

**Standby**
- Starts after the idle time you choose. Faces: Classic, Hands, Flip, Sun, Lava, Water, Sea (Biokovo, live waves), Moon (real phase), Weather (animated), Nixie, Typewriter, Agenda. Choose up to 3 and swipe between them.
- Night dimming 30 s after standby starts in a dark room; the first tap only brightens.
- **Sunrise**: before each alarm the screen slowly turns warm and bright (10–30 min, Settings → Alarm).
- Auto brightness from the light sensor; wave a hand to wake; burn-in shift every minute.

**Alarms**
- Own alarm engine (foreground service, survives reboots, watchdog re-checks every 30 min).
- Fade-in, volume, sound choice; snooze with any button or by clapping; auto-snooze twice, then quiet.
- **Morning summary** read out loud when you stop the alarm: time, weather, warnings, sea and wind, today's calendar.
- Optional radio station after that.

**Music**
- **Radio**: radio-browser.info, most played in Croatia, search, ★ favourites. Own stream reader (ICY, playlists, redirects, slow servers).
- **Music app**: the ♪ tile opens OpenTune (YouTube Music) / Spotube / … chosen in Settings → Music; the home card and standby control it.
- **Sleep timer** ☾: 15–90 min, fades out, stops radio and music.

**Voice & claps** (offline, nothing leaves the clock)
- Wake word ("hey clock", "computer", …) with Vosk speech recognition (English).
  Says: *"what time is it"*, *"what's the weather tomorrow"*, *"set an alarm for half past six on weekdays"*,
  *"timer for ten minutes"*, *"play the radio"*, *"play music"*, *"next song"*, *"pause"*, *"sleep timer thirty minutes"*,
  *"volume five"*, *"show calendar"*, *"what's next on my calendar"*, *"good night"*.
- **AI answers** (optional): anything that isn't a command goes to a free Groq model (`openai/gpt-oss-20b`) –
  only the recognised text is sent. Key from console.groq.com → ⚙ Settings → Voice, or the web panel.
- Also: *"how is the sea"*, *"how windy is it"*, *"good morning"* (the summary).
- Claps 2/3/4 → configurable (wake, play/pause, say time, listen); clap to snooze/stop the alarm.

**Web control panel** – `http://<clock-ip>:8080` on your phone, protected by a password (⚙ Settings → System); from anywhere via Tailscale; installable as a home-screen app
- On-screen message / say it out loud, alarms, radio, music controls, sleep timer, volume, standby, settings
  (weather, source, calendars, warning region, sunrise, update repo), **backup & restore** of all settings.

**System**
- Self-update from this repo's GitHub Releases (⚙ Settings → System → Check for updates).
- Full-screen settings that never time out; other screens return to standby after the idle time.

## Install / update

```bat
tools\windows\install-hodiny.bat Hodiny-4.5.apk 192.168.1.107
```

Grants the microphone, music control, alarm-over-apps and self-update permissions and makes Hodiny the home screen.
Optional Android tuning for 1 GB RAM: `tools\windows\clock-tune.bat` (undo: `clock-untune.bat`). Details in [docs/INSTALL.md](docs/INSTALL.md).

## Web API

All endpoints need the PIN as header `X-Pin: 1234` (or `?pin=1234`). `GET /api/status` returns everything as JSON.
POST (form-encoded): `message` (text, seconds) · `speak` (text) · `alarm/add` (time=HH:MM, days bitmask Mon=1) ·
`alarm/toggle` / `alarm/delete` (id) · `radio/play` (i = favourite index) · `radio/stop` · `music/play|pause|next|prev|stop` ·
`sleep` (min) · `volume` (v 0–100) · `standby` (on 0/1) · `settings` (weather, source, calendar, region, sunrise, repo) ·
`restore` (raw backup JSON). `GET /api/backup` downloads the backup.

```bash
curl -H "X-Pin: 1234" -d "text=Dinner's ready" -d seconds=30 http://192.168.1.107:8080/api/message
```

## Building from source

No Gradle – plain `aapt` + `javac` + `dx` against API 23 (Debian/Ubuntu or WSL):

```bash
sudo apt install android-sdk-platform-23 aapt dalvik-exchange apksigner zipalign default-jdk
./build.sh          # → Hodiny.apk
```

- Java 8, no lambdas (old `dx`). All UI is built in code (`Ui.java`), sizes are fractions of the screen height.
- `lib/armeabi-v7a/libvosk.so` is from [vosk-android 0.3.45](https://github.com/alphacep/vosk-api/releases);
  `libhodinyvosk.so` is our JNI bridge (`native/voskjni.c`, built by `native/build.sh` with clang + lld, no NDK).
- **Signing**: `build.sh` signs with `hodiny.keystore` (password `hodiny`). It is *not* in git. Keep a copy –
  without the same key the clock refuses updates and you have to uninstall (losing settings; use the panel's backup first).

### Releases (GitHub Actions)

Bump `versionCode` + `versionName` in `AndroidManifest.xml` and push to `main`: `.github/workflows/release.yml`
builds, signs and publishes `Hodiny-<version>.apk` as a release; the clock finds it via *Check for updates*.
One-time setup: repo → Settings → Secrets and variables → Actions → New secret **`KEYSTORE_B64`** =
the output of `base64 -w0 hodiny.keystore` (PowerShell: `[Convert]::ToBase64String([IO.File]::ReadAllBytes("hodiny.keystore"))`).

### Layout

```
src/cz/mathex/hodiny/
  MainActivity        home screen, standby, sunrise, weather card, now playing, voice UI
  HomePager/HomePages swipeable calendar and weather pages
  StandbyFace         the standby faces (Canvas, also used as previews)
  Alarms, AlarmReceiver, RingService, RingActivity, AlarmsActivity, AlarmEditActivity, WheelView
  Weather             DHMZ / Open-Meteo / wttr.in → one model;  Warnings  DHMZ warnings (MeteoAlarm)
  Sea                 waves, sea temperature, Adriatic wind names;  Morning  spoken summary;  Ai  Groq answers
  CalendarFeed        iCal parser (RRULE, EXDATE, TZID);  Holidays  Croatian public holidays
  RadioActivity, RadioService, RadioStream   radio browser, playback, own HTTP/ICY stream reader
  Music, SleepTimer   music app control (MediaSession / media keys), sleep timer
  VoiceListener, VoiceCommands, Voice, VoiceModel, Vosk   offline assistant
  ClapDetector, ClapActions   claps
  RemoteServer        web panel + JSON API (assets/remote.html);  Backup  settings export/import
  SettingsActivity    full-screen settings;  Updater  GitHub Releases self-update
  App                 watchdog;  Ui  colours, fonts, helpers
tools/                simg2img.py, patch_vbmeta.py, windows/*.bat
docs/INSTALL.md       flashing + setup guide
```

## Credits

- [mathexresources/g04x-launcher](https://github.com/mathexresources/g04x-launcher) – the original Hodiny
- [bkerler/mtkclient](https://github.com/bkerler/mtkclient) – the BROM exploit that makes all of this possible
- [Vosk](https://alphacephei.com/vosk/) offline speech recognition (Apache 2.0)
- [Groq](https://groq.com), [DHMZ](https://meteo.hr), [MeteoAlarm](https://meteoalarm.org), [Open-Meteo](https://open-meteo.com) (forecast + marine), [wttr.in](https://wttr.in), [radio-browser.info](https://www.radio-browser.info)
- [Space Grotesk](https://github.com/floriankarsten/space-grotesk) font (SIL OFL 1.1)
