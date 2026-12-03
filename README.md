# Cinema: a home screen for Android TV

Cinema replaces the Android TV home screen with one built around what you watch: where you left off, the series
you follow, and the apps you use, with the focused show's artwork filling the screen. It was made for a Sony BRAVIA
(Android TV 10) in Belgium, so the TV guide and series features use the Flemish channels and their apps (VRT MAX,
VTM GO, Play). Everything else works on any Android TV.

## What it does

### Continue watching
- Picks up where you left off in **Plex** (from your own server) or **Netflix**, or both in a row each.
- OK resumes the episode in its app at the right spot; the hero shows the episode, the time left and its artwork.
- Plex is linked with a code at plex.tv/link: the TV never sees your password.

### Following series
- Hold OK on any programme in the TV guide to **follow its series**. A **Following** row then shows each series'
  latest episode, with Telenet's still, season and episode. Reruns are left out.
- OK opens the series' page in **VTM GO, VRT MAX or Play**, with the app's own "continue" button selected.
- **VTM GO and VRT MAX keep the row up to date by themselves:** stop partway and the card shows that episode's
  progress and time left; watch to the end and it counts as seen. For Play, which doesn't share what it plays, hold
  OK on a card and pick **Seen**.

### TV guide
- A programme grid for VRT 1, VRT Canvas, VTM, VTM 2, Play, VTM 3, VTM 4, Ketnet, Ketnet Junior, the Play and VTM
  theme channels, and the **Jupiler Pro League** on DAZN (when the DAZN app is installed).
- **A week back and a week ahead**, any time of day: ⏪ ⏩ jump a day, ⏯ back to now. Followed series have an orange dot.
- OK opens the channel's **livestream** in its broadcaster's app; for the Pro League, DAZN opens on its competition page.
- **Program +/−** switches to the next or previous channel while you watch one opened from the guide, also across apps.
- The remote's **Guide** button opens and closes it from anywhere.

### Your apps
- Your media apps in rows of seven. The focused app fills the screen with its own artwork: what you last watched in
  it, or the top of what it publishes for the TV home screen.
- **All apps** lists everything, your row first with a tick: hold OK to put an app on the row or take it off. Hold OK
  on an app in the row to move it or remove it. New apps join the row by themselves (utilities stay in All apps).
- Logo-only banners get a clean tile. With **SmartTube** installed it takes YouTube's place, on a YouTube tile with
  "smart" under the logo; YouTube itself can still be added next to it.
- Inputs, All apps and Settings stay one press away in the top bar.

### Two layouts
- **Rows** (the default): Continue watching on top, your apps in rows below.
- **Band:** your apps in a band on the right, the **TV guide** first. The focused app is always in the middle, full
  size with the focus ring; the ones above and below it are smaller and fainter (90, 80, 70 %). Up and Down turn the
  band, which goes round. Below the hero, one row for the focused app: Continue watching for Plex, Netflix and other
  apps that publish it (SmartTube: one of its home-screen rows, Recommended by default); the episodes of the series you
  follow for the TV guide; and for VRT MAX, VTM GO and Play, the followed series on their channels (those apps publish
  nothing themselves). No row when an app has nothing. With fewer than seven apps, the band shows as many above the
  middle as below it, never one twice. **Settings** is the band's last tile: its row holds Inputs, All apps, the TV's
  settings and the classic home screen (OK on the tile goes into its row).
- Switch: hold OK on Settings (rows), or the last card in the Settings tile's row (band).

### Remote buttons
- Any spare button on the remote can open an app or the guide: hold OK on the app, pick **Assign a remote button**,
  press the button. The Google Play button opens Plex out of the box.
- When another app is the default home screen (Google TV), Home and the TV starting up open Cinema instead.

## Using it

| Remote | What happens |
|---|---|
| OK | Opens the app, resumes the episode, opens the series or the channel |
| Hold OK on an app | Move it, remove it, or assign a remote button to it |
| Hold OK on Netflix or Plex | Use it for Continue watching, or give it a second row |
| Hold OK on a programme in the guide | Follow its series, or stop |
| Hold OK on a Following card | Seen (hidden until the next episode), or stop following |
| Hold OK on the guide button (top bar) | Show, move or remove the Following row; assign buttons to the guide |
| Guide | The TV guide, from anywhere |
| ⏪ ⏩ ⏯ in the guide | A day back or ahead, back to now |
| Program +/− | The next or previous channel, while watching one from the guide |
| Home or Back | Back to the start of the home screen (band: back to the band; Home: to the TV guide) |
| Hold OK on Settings (rows) | Switch to the band layout |
| Hold OK on an app in the band | Move it (a bar at the top says it: Up/Down carry it, OK puts it down, Back cancels), move it to the top, remove it, assign a remote button to it; for SmartTube, pick its row (Recommended, Subscriptions or History) |
| Up / Down in the band | Turn the band; also from the row, which then shows the next app's row |
| Left / Right in the band | Through the focused app's row: from the band into its first card; Left on the first card back to the band |

## Install

Download the newest `cinema-launcher-<version>.apk` from the
[Releases page](https://github.com/PieterLingier/bravia-cinema-launcher/releases). Switch on developer mode on the TV
(Settings > Device Preferences > About, press OK on "Build" seven times), then network debugging in Developer options,
and from a computer:

```powershell
adb connect <TV-IP>:5555
adb install -r cinema-launcher-1.17.apk
```

A newer version installs the same way, over the old one; your Plex link, app order, buttons and followed series stay.

### Make it the home screen

On Android TV, Google's home screen keeps the Home button as long as it's enabled. Disable it (it stays installed,
and voice search, the Assistant, settings and every app keep working):

```powershell
adb shell pm disable-user --user 0 com.google.android.tvlauncher
```

On **Google TV**, leave Google's home screen on (it also runs the settings panel) and switch on Cinema's remote
buttons service instead (below): Home and start-up then open Cinema.

### Optional permissions

Each one switches on a part of Cinema; without it, that part steps back gracefully.

| For | Command or setting |
|---|---|
| App artwork, Continue watching from Netflix | `adb shell pm grant local.cinema.launcher android.permission.READ_TV_LISTINGS` |
| Resuming Plex while Plex is on screen | `adb shell appops set local.cinema.launcher SYSTEM_ALERT_WINDOW allow` (Cinema never draws over other apps) |
| Remote buttons, the Guide button, Program +/−, Home on Google TV | Settings > Device Preferences > Accessibility > **Cinema: remote buttons** |
| VTM GO and VRT MAX progress in the Following row | `adb shell cmd notification allow_listener local.cinema.launcher/local.cinema.launcher.SessionWatch` |

What they see: **read TV listings** is the artwork and Watch Next items apps publish for the TV home screen. The
**accessibility service** acts only on the buttons you assigned (every other key passes on unchanged) and notes
which app a window belongs to; it doesn't read the screen. **Notification access** is how Android shows other apps'
media sessions (what VTM GO and VRT MAX play and where); Cinema reads no notifications.

On Android 13 and newer the accessibility switch can be greyed out for apps installed outside the Play Store: allow
it under the app's info ("Allow restricted settings").

### Go back to the Google home screen

```powershell
adb shell pm enable com.google.android.tvlauncher
```

To remove Cinema completely, go back first, then `adb uninstall local.cinema.launcher`.

## Where the data comes from

- **Plex:** your own server, found through plex.tv; the first address that answers is used (home network first,
  Plex's relay last).
- **Netflix and app artwork:** what the apps publish to Android's TV provider for the home screen. Netflix shares no
  progress or episode numbers, so its row shows Netflix's own artwork.
- **TV guide and Following:** Telenet's online TV guide, which needs no account. It isn't an official interface, so it
  may stop working one day; the channels still open then. Only broadcast series can be followed, not streaming-only ones.
- **VTM GO and VRT MAX progress:** their media sessions, while they play (VRT MAX's ads are left out).

## Build

Needs JDK 17 and the Android SDK with platform 35 and build-tools 35.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, then:

```powershell
.\gradlew.bat assembleRelease
```

The APK lands in `build\outputs\apk\release\`. On Windows, a deeply nested folder can exceed the path limit;
`-Pcinema.buildDir=C:\some\short\path` moves the build output. Release builds are signed with the building PC's
debug key, so a build from another PC can't update an installed copy in place: uninstall it first.

## Code

| File | Role |
|---|---|
| `HomeActivity.kt` | The home screen: hero, rows, top bar, backdrops; the band layout |
| `AppBand.kt` | The band layout's turning band of apps: sizes and places the tiles by their distance from the middle |
| `Rows.kt` | The tiles of the rows and the focus zoom |
| `Apps.kt`, `AllAppsActivity.kt` | Which apps are on the row and in what order; All apps |
| `SmartTube.kt`, `TileBackground.kt`, `BannerArt.kt` | SmartTube's tile, plain tiles for logo-only banners, banner backdrops |
| `Plex.kt`, `PlexLinkActivity.kt`, `PlexWatch.kt` | Plex sign-in, server, Continue watching, and resuming once Plex is ready |
| `TvArt.kt` | What apps publish for the TV home screen: artwork, Watch Next, Netflix's row |
| `GuideActivity.kt`, `GuideView.kt`, `TvGuide.kt` | The TV guide screen, its grid, and loading Telenet's guide |
| `Channels.kt` | The guide's channels, their livestream links, opening them, Program +/− |
| `Episodes.kt`, `SessionWatch.kt` | Followed series and the Following row; what VTM GO and VRT MAX play |
| `ButtonService.kt`, `RemoteButtons.kt` | Assigned remote buttons, the Guide button, Home on Google TV |
| `Prefs.kt` | Cinema's settings on the TV |

All code is in `src/main/kotlin/`; the channel list and its order are in `Channels.kt`.

Plex is resumed with its own link format, `plex://watch/video?uri=server://<server>/com.plexapp.plugins.library/library/metadata/<id>&offset=<seconds>`,
sent once Plex reports it's ready (through the accessibility service; otherwise after 9 s): a Plex that is still
starting ignores links or shows "Can't reach server".

## License

MIT, see `LICENSE`. Space Grotesk font: SIL Open Font License, see `licenses/SpaceGrotesk-OFL.txt`. The settings
icon is adapted from Feather Icons (MIT).
