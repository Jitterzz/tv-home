# tv-home

**Make a slow, ad-filled Android TV fast and clean again.** Debloat it over Wi-Fi and give it a
tiny Apple TV-style home screen with rotating nature wallpapers. You can hand the whole thing to
Claude Code with one prompt, or do it by hand with the scripts here.

![Before: Google TV home with a sponsored hero. After: clean dock over a Lake Louise wallpaper](before-after.png)

On a 2 GB TCL Google TV this disabled 25 bloat apps and cut the home screen's memory use from
192 MB to 83 MB. Everything is reversible: packages are disabled, never uninstalled.

## Do it with Claude Code (easiest)

1. On the TV: Settings → System → About → press OK on **Build** 7 times → back → Developer options
   → turn on **USB debugging**. Keep the TV on, on the same Wi-Fi as your computer.
2. Clone this repo, open Claude Code inside it (so it can reuse the launcher and scripts), and paste:

   ```text
   My Android TV is slow and full of ads. Find it on my Wi-Fi, connect over ADB, and debloat it:
   disable the manufacturer's ads, telemetry and junk (reversibly, never uninstall), asking me first
   about apps and features I might use. Then build and install a fast, minimal Apple TV-style home
   screen with a dock of my favourite apps and rotating nature wallpapers. Back up before changing
   anything, check every step with screenshots from the TV, and give me a restore script.

   Heads-up from people who've done this: use the adb-shell Python package if macOS blocks adb; on
   Google TV also disable com.google.android.tungsten.setupwraith or it hijacks the Home button; and
   test the Home button from inside an app.
   ```

3. Accept "Allow USB debugging?" on the TV when asked, then answer a few questions: which apps you
   use, which go in the dock, whether you want wallpapers.

The prompt is short on purpose; Claude works out the details. The gotchas below are there in case it gets stuck.

## Do it by hand (macOS)

```bash
./setup.sh                                                  # Python ADB client, JDK 17, Android SDK
tools/find-tv.sh                                            # finds the TV, saves its IP
tools/venv/bin/python -I tools/tv.py --probe                # model, Android version
tools/disable.sh examples/tcl-google-tv-g07/debloat.txt     # or your own list, see examples/
launcher/build-and-install.sh                               # build + install the launcher
```

Undo everything with `tools/restore.sh <the same list>`.

## Do it on Windows (TV-Kit)

Download `TV-Kit.zip` from this fork's [latest release](../../releases/latest), extract it and double-click
`TV-KIT.bat`. It lists the TVs on your network and uses only the one you pick (Wireless debugging pairing codes
included; TV-SHOT.bat and RESTORE.bat ask the same way), backs everything up, shows what it will
turn off and waits for Enter, installs the launcher GitHub built here with a dock of your most-used apps and its
screensaver, checks the Home button from inside an app, and saves screenshots from the TV.
`RESTORE.bat` puts everything back. Never uninstalls anything. See [tv-kit/README.txt](tv-kit/README.txt).
Running it again later updates the launcher and keeps the dock you set on the TV.

## What's here

| Path | What it is |
|---|---|
| [PROMPT.md](PROMPT.md) | The prompt for Claude Code / any coding agent |
| [launcher/](launcher/) | The home screen. 4.7 MB including the wallpapers; plain Android, no background services. It goes online to check this fork for a newer version, and for the online backgrounds when one is picked |
| [launcher/res/values/config.xml](launcher/res/values/config.xml) | Starting dock, hidden apps, Live TV app, grid columns, where updates come from |
| [tools/tv.py](tools/tv.py) | Pure-Python ADB client: shell, batch, screenshots, chunked APK push |
| [tools/find-tv.sh](tools/find-tv.sh) | Finds Android TVs on your Wi-Fi |
| [tools/type.sh](tools/type.sh) | Type into the TV's on-screen keyboard from your laptop (`tools/type.sh` alone prompts hidden, for passwords) |
| [tools/disable.sh](tools/disable.sh), [tools/restore.sh](tools/restore.sh) | Apply / undo a debloat list |
| [examples/](examples/) | Debloat lists per TV model |

## The launcher

- Clock, greeting, date and the weather top-left. Frosted pills top-right for **Wi-Fi** (shows the network name,
  or Ethernet) and **Settings**, plus **Inputs** on a TV with HDMI inputs, like a TCL (each HDMI port by name,
  with the device plugged into it, then Live TV) and **Update** when a newer version is out.
- A dock of your favourite apps on a band of smoked glass, as dark as the screen round it and with the
  background's colours muted: each app's logo on its own lighter glass tile, cut out of its
  banner (`Logos.java` works out the banner's background from its edges, plain or gradient, adds any soft
  gloss or glow across it, and takes it out, leaving clean edges with no rim of the old background; a
  banner that's a picture shows smaller instead), and a soft light on the one in focus. Its name
  appears above it. Press Down for every other app in a grid.
- **Settings** fills the screen: Home shrinks into a live preview on the left and the settings are on a
  panel on the right. Moving onto a choice shows it on the preview first; OK keeps it, Back leaves Home as
  it was. Sections: Look (Glass, Classic with the full banners and a white ring, or Bold: the dock and apps
  in one go), Background, Dock, App tiles, Outlines & focus, Clock, Screen & text, TV settings
  (shortcuts to Wi-Fi, Bluetooth, picture and sound, the screensaver, storage, apps, date and time,
  developer options, or all of the TV's settings) and Reset Home.
- 12 nature photos crossfade every minute, with a scrim so text stays readable. Swap them in
  `launcher/assets/wallpapers/` (1920×1080 JPEGs, credits in `launcher/WALLPAPER-CREDITS.md`, names
  in `launcher/res/values/wallpapers.xml`). **Settings > Background** picks those, the pictures on the
  TV (sent with Send Files to TV, or on a USB drive), 24 online categories, one picture, or plain black.
  The online ones come from Bing's photo of the day (a public archive of every one since 2010: Around the
  world, Forests, Mountains, Waterfalls & lakes, Oceans & coasts, Night skies, Hidden wonders, From above,
  Deserts & canyons, Snow & ice, Animals, Cities & landmarks, Space, and World in motion, Bing's moving
  backgrounds), Wikimedia Commons (its featured pictures in Wikimedia's finest, and in the landscape,
  mountain, coast and wonder categories; Black cats & kittens, photographed in 4K or more), NASA's image library (Earth from space, and nebulas and galaxies in Space; public
  domain, no key) and public GitHub wallpaper repos (Landscapes, Nature, Painted worlds, Anime landscapes,
  Games, and Animated scenes and Games in motion, video loops); the sources and word filters are in
  `launcher/assets/backgrounds.json`. Hold OK on categories or single pictures to add them to **Your
  mix**, which takes turns between all of them (on a category, Hold OK can also keep just the picture
  showing). Each shows behind as you move to it; the ones that take turns change every minute (or
  every 5, 10 or 30 minutes, every hour or once a day). Online ones download when they're shown,
  into a cache that keeps the newest 400 MB.
- The screensaver (TV-Kit sets it) shows whatever Settings > Background shows, a new picture every 20
  seconds, drifting slowly, with the time, the weather and the picture's name in the corner.
- Deterministic D-pad focus, remembers the last tile, picks up newly installed apps on return.

Change the dock with the remote: hold OK on any app (or press Menu) to add it to the dock, move it
left or right, or take it out. **Settings > Dock** sets how many apps it holds (3 to 8, 6 to start;
they share the dock's width, so more apps means smaller tiles), the band behind it (glass, frosted,
dark, the focused app's color or none) and its shape, names under every app, and the big title. **App
tiles**: logos on glass, banners or icons, corners, spacing, apps per row, names in All apps, and A to Z
or newest first. **Outlines & focus**: a soft light, a ring, a glow or both in white, the app's own color
or eight others, three widths, an outline on every app, how much a focused app grows, and the color glow
(it tints the picture behind Home the focused app's colour; off to start). **Clock**:
top left, big and centered, or analog; its font (Standard, or one of seven free Google Fonts in
`launcher/assets/fonts`, each with its Open Font License) and weight, seconds, 12 or 24 hours, the
greeting and date, your name in the greeting, and the weather in °F or °C (from Open-Meteo, for where
GeoJS places the TV's internet address: free services with no account; turn it off and neither is
asked). **Screen & text**: the font for names and words, the picture's name, a slow photo motion,
dimming, and the Inputs pill (Auto shows it on a TV with inputs). `config.xml`'s
`dock_apps` is only the starting dock. **Settings > Reset Home** puts the dock (as TV-Kit set it),
every look and the background back to how Home started; RESTORE.bat is what puts the TV itself back.

Updates: every push to `main` builds a release (`.github/workflows/build-apk.yml`). With the
`KEYSTORE_PASSWORD` secret set, Home on the TV checks the latest release and shows an **Update** pill
when its `versionCode` is higher than the installed one; pressing it downloads the APK and installs it
through Android's own installer.

## Gotchas we hit

- **macOS blocks the `adb` binary** on the local network ("No route to host"). `tools/tv.py` uses
  the `adb-shell` Python package instead.
- **Google TV hijacks the Home button.** With the stock launcher disabled, the setup app
  (`com.google.android.tungsten.setupwraith`) has a higher HOME priority than any third-party
  launcher. The install script disables it; `restore.sh` re-enables it.
- **Home opened the launcher behind the current app**, because of a stale home task from switching
  launchers. Force-stopping the launcher and `com.android.tv.settings` and pressing Home fixes it.
  The install script does this.
- **Chained `pm` commands** (`pm disable a; pm disable b`) can silently stop after the first. The
  scripts run one per shell call.
- **Apps installed from the Play Store didn't appear**, because the package broadcast was missed
  while another app was in front. The launcher re-checks with `getChangedPackages` on every return.
- **Unsplash blocks scripted downloads** with a bot check. The wallpapers come from Wikimedia
  Commons Featured Pictures instead.

## Supported TVs

Android TV and Google TV: TCL, Xiaomi/Redmi, Hisense, Sony, OnePlus, Realme, Nvidia Shield,
Chromecast with Google TV, Google TV Streamer and most others. Not Samsung (Tizen), LG (webOS) or Fire TV.
The launcher needs Android 11 or newer, which every TCL Google TV has: the first ones (2021) shipped with
it, and current ones run Android 12 or 14. Its layout is in the TV's own units, so a TV that draws its menus
at 720p looks the same as one at 1080p. Tested on: TCL Google TV (Android 11) and Google TV Streamer.
Add yours to `examples/`.

## Credits

Inspired by [Gathin23/tv-vibehack](https://github.com/Gathin23/tv-vibehack). Wallpaper photos are
from Wikimedia Commons under their own licences, see
[launcher/WALLPAPER-CREDITS.md](launcher/WALLPAPER-CREDITS.md). Code is MIT, see [LICENSE](LICENSE).
