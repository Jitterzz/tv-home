TV-KIT - clean up an Android TV / Google TV and give it the tv-home launcher
==========================================================================

Nothing is ever uninstalled. Apps are only turned off ("disabled"), every
change is written down first, and RESTORE.bat puts the TV back the way it was.

BEFORE YOU START, on the TV (2 minutes, with the remote):
  1. Settings > System > About > select "Android TV OS build" 7 times
     until it says "You are now a developer".
  2. Settings > System > Developer options:
       TV on Wi-Fi:     turn on "Wireless debugging" (allow it on this network)
       TV on Ethernet:  turn on "USB debugging"
  3. Keep the TV on, on the same network as this PC.

THEN: double-click TV-KIT.bat. It
  - finds the TV on your network and connects (if the TV shows a pairing
    code, choose "Pair device with pairing code" on the TV and type the
    code here; when the TV asks "Allow debugging?", tick "Always allow"
    and choose Allow)
  - names the TV it found and asks if it's the one, the first time in a
    folder: N leaves it alone and looks for another. Use a new TV-Kit
    folder for each TV; each folder keeps its own TV and backups.
  - backs everything up (backups\)
  - shows you exactly what it will turn off, and waits for Enter
  - turns off ads, tracking, junk, casting, Ambient mode and unused apps
    that came with the TV; Google Assistant and voice stay on
  - installs the tv-home launcher with a dock of your most-used apps and
    its screensaver, and makes it the home screen (Google TV's
    home screen goes straight back on if the Home button doesn't open it)
  - takes screenshots from the TV after each step (shots\)
  - makes SEND-TO-CLAUDE.zip: attach it in the chat so Claude can check

TV-SHOT.bat takes one screenshot of whatever the TV shows right now
(shots\tv-now.jpg) and changes nothing.

ON THE TV, AFTERWARDS
  - Hold OK on any app (or press the remote's Menu key) to add it to the
    dock, move it left or right, or take it out of the dock.
  - Settings (top right) > Background picks what's behind Home: the
    built-in photos, pictures you send to the TV (Send Files to TV),
    24 online categories (Bing's photo of the day since 2010 by
    subject - forests, mountains, night skies, hidden wonders and
    more - Wikimedia's featured pictures, black cats and kittens in
    4K, NASA's Earth from space, wallpaper collections on GitHub,
    games, and moving scenes), one
    photo, or plain black. Hold OK on categories or single pictures
    to add them to "Your mix", which takes turns between all of them.
  - Settings fills the screen: Home shrinks into a live preview on the
    left. Moving onto a choice shows it there first; OK keeps it, Back
    leaves Home as it was. Look changes the dock and apps in one go
    (Glass: logos on glass tiles; Classic: the full banners; or Bold).
    Dock, App tiles, Outlines & focus, Clock, and Screen &
    text: the dock's size and band, how the apps look (logos, banners or
    icons, corners, spacing, names), the focused app's light or outline
    and its color, the clock's style (top left, big and centered, or
    analog), font, seconds, your name and the weather, the text font,
    picture names, photo motion, dimming, and the Inputs button.
  - Settings > TV settings: straight to Wi-Fi, Bluetooth, picture and
    sound, the screensaver, storage, apps, date and time, or
    developer options (to turn USB debugging off after TV-KIT).
  - The screensaver shows the same pictures Home does.
  - On a TV with HDMI inputs (a TCL, say), Inputs (top right) switches
    to each HDMI port or Live TV.
  - Settings > Reset Home puts Home back to how it started. RESTORE.bat
    on the PC is what puts the TV itself back the way it was.
  - When a new version of the launcher is out, an "Update" button shows
    at the top of Home. Press it, then choose Update if Android asks.
    Running TV-KIT.bat again updates it too, and keeps your dock.

To change what gets turned off, edit the "David's answers" lines at the
top of tools\tvkit.ps1 (set one to $true to keep that feature on).

RESTORE.bat
  Puts the TV back the way it was in the first backup: every app turned
  back on, changed settings put back, Google TV's home screen back as the
  home screen, and the launcher turned off.
    RESTORE.bat -RemoveLauncher            also deletes the launcher
    RESTORE.bat -Backup "backups\<folder>" restores a later backup

FOLDERS (made by the scripts)
  backups\   one folder per backup
  shots\     screenshots taken straight from the TV
  logs\      every command each run used
  state\     which TV, which backup is the original, what was changed

adb: if it isn't on this PC, TV-Kit offers to download Google's official
platform-tools into this folder (it asks first; nothing is installed).

The launcher is tv-home by mihirgupta0900 (MIT, github.com/mihirgupta0900/
tv-home), built from your fork. Its wallpapers are Wikimedia Commons photos
under their own licences (launcher/WALLPAPER-CREDITS.md). TV-Kit is MIT too.
