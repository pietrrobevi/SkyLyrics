# Sky Lyrics

![Cinema look](screenshots/cinema-karaoke.png)

Lyrics floating in the sky, in time with your music. Inspired by the cinematic lyric style of TikTok music lives: big white words for the line being sung, blue-grey words for what comes next, smaller tilted lines scattered around the upper half of your view.

* **Minecraft Java 1.21.11**, Fabric Loader 0.17+, Fabric API
* **Client-side only.** Nothing is sent to the server, so it works on any server (DonutSMP included). The text in the sky is client-side display entities only you can see.
* Author: **7r3nnie (on discord)** · Licence: MIT · Mod id `skylyrics`

## Install

1. Install Fabric Loader for 1.21.11 and put **Fabric API** in `mods/`.
2. Put `skylyrics-1.0.0.jar` in `mods/` (not the `-sources` jar).
3. Start the game and press **Ä** (the key right of Ö on a Nordic keyboard; on US layouts this is the `'` apostrophe key). Rebind it under *Options > Controls > Key Binds > Sky Lyrics*. There are also two optional keys there, *Pause / resume* and *Stop*, which start unbound.

Everything the mod stores is in `config/skylyrics/`:

| File / folder | What |
|---|---|
| `songs/` | your own music and lyrics files |
| `config.json` | settings (safe to delete: you get the defaults back) |
| `songs.json` | per-song offset and chosen LRCLIB version |
| `spotify.json` | only the Spotify refresh token (deleted on Disconnect) |
| `cache/` | LRCLIB and Jamendo cache |
| `errors.log` | full error details if something breaks |
| `removed/` | songs you removed in the menu (moved here, not deleted) |

## Music sources

### Your own songs
Drop files into `config/skylyrics/songs/` (or drag them onto the game window while the menu is open).

* Audio: **.ogg**, **.wav** (8/16/24/32-bit PCM and 32-bit float) and **.mp3**.
* Name them `Artist - Title.ogg`, with lyrics next to them as `Artist - Title.lrc` (synced) or `.txt` (plain). Similar names (case, `_`, punctuation) still match.
* A lyrics file without audio shows an orange **No audio** badge and runs on a silent timer.
* **.m4a, .flac, .opus** are listed but can't be played. The menu shows how to convert them, for example:
  `ffmpeg -i "Song.flac" -c:a libvorbis -q:a 6 "Song.ogg"`
* If a song has no lyrics, Sky Lyrics looks it up on LRCLIB **when you press Play** and saves the result next to the song as `.cached.lrc`. You can switch this off in the Player tab.

LRC support: `[offset:]`, several timestamps on one line, enhanced word timing (`<mm:ss.xx>`), blank timestamps as breaks. Broken lines are skipped and never crash anything.

### Free music (Jamendo)
Creative Commons music. Get a free client id at https://devportal.jamendo.com, paste it in the Search tab, then search. The track's licence is shown while it plays, and tracks are cached as Ogg.

### Lyrics only (LRCLIB)
Search LRCLIB and run the lyrics on a silent timer, for example to sing along with music playing somewhere else.

### Spotify (follow what you play)
Sky Lyrics can **follow** what Spotify is playing and show matching lyrics from LRCLIB. It **never** captures, records or plays Spotify audio, never uses Spotify's private lyrics endpoints or cookies (`sp_dc`), and never scrapes.

**Setup: none.** Open the Spotify desktop app on the same computer, play a song, open the menu (Ä) and press the green **♪ Show Spotify lyrics** button. That's it:
* No login, no developer account, no Client ID. Works with **Spotify Free and Premium**.
* If Spotify is open, the menu starts on the Spotify page by itself, and you get a one-time hint in game.
* Sky Lyrics remembers the choice, so next time lyrics just appear.
* Play / pause / previous / next / seek in the menu control the Spotify app (free accounts too).

![Spotify panel](screenshots/spotify-panel.png)

How it reads Spotify without a login: Windows has a system "now playing" service (the one behind the volume pop-up). Sky Lyrics keeps one small hidden PowerShell process that reads it once a second, and stops it when you stop following or quit. macOS uses AppleScript and Linux uses `playerctl` (install it if the menu asks).

**Listening on your phone, a console or the web player?** That needs a Spotify account login, because the music is not on this PC. The menu has a 3-step guide under *"Listening on your phone, a console or the web player?"*:
1. **Open Spotify's "Create app" page.** The button opens it and copies the redirect URI `http://127.0.0.1:43117/callback` for you. Give it any name, paste the redirect URI, press Add, tick **Web API**, accept, Save.
2. **Copy the Client ID** on your new app's page. Sky Lyrics notices it in the clipboard and starts the login by itself (or paste it into the box).
3. **Log in with Spotify** in the browser and press Agree. Done.

Since February 2026 Spotify only allows this for apps whose owner has **Spotify Premium**, and each app allows only up to **5 users** added under *User Management* ([Spotify blog](https://developer.spotify.com/blog/2026-02-06-update-on-developer-access-and-platform-security), [migration guide](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide)). That is why Sky Lyrics can't ship one shared login for everyone, and why the no-login mode is the default. Use of the Web API falls under the [Spotify Developer Terms](https://developer.spotify.com/terms). Don't share your Client ID in a public modpack.

The **Use** switch (next to *Stop showing Spotify lyrics*):
* **Automatic** (default): your account if you connected one, otherwise the Spotify app on this PC. If the account stops working (expired, no Premium), it falls back to the app on this PC and tries the account again later.
* **Spotify app on this PC** or **Spotify account**: force one.

How following works:
* The app on this PC is read every second; the account every 2.5 s, waiting for `Retry-After` when Spotify says "too many requests".
* The clock is progress + elapsed time (+ half the round trip for the account). Drift under 200 ms is ignored, and larger drift is corrected smoothly (up to 6% speed change). A jump over 1.5 s counts as a real seek.
* Lyrics come from LRCLIB within 3 s of the track's length, preferring synced lyrics. Extras like "(feat. ...)" and "- Remastered 2011" are removed before searching. Plain lyrics are spread over the song and marked **approximate**.
* Lyrics are cached per track. You can pick another LRCLIB version in the Player tab, and that choice is remembered.
* Ads hide the lyrics. Podcasts and local files show "no lyrics".
* Account mode: scopes `user-read-playback-state`, `user-read-currently-playing` and (for the buttons) `user-modify-playback-state`. PKCE, no client secret. **Disconnect** deletes `spotify.json`. The refresh token is never written to the log.

## The menu

The panel takes at most about 55% of the screen height and stays above the hotbar. **◉ Peek** hides it so you can see the sky, and any click or key brings it back.

* **Header:** previous line, play/pause, stop, next line, title, **↺ Reset**, Peek, close. *Reset* removes the lyric text from the sky and draws it fresh, in case it ever looks stuck or glitched. It only resets the text: your settings and the song keep going.
* **Search:** My songs / Free music / Lyrics only / Spotify, with search, rescan, open folder and drag-and-drop.
* **Player:** seek bar, ±5 s, line jumps, volume, a *Test sound* chime, offset in ±50 ms steps (per song), repeat, pause with the game, hide lyrics, LRCLIB versions, lead-in, an audio latency fix, and a sync debug overlay.
* **Looks:**
  * 14 presets: Cinema (default), Cream Pixel, Neon Pink, Aurora, Sunset, Ocean, Gold, Ice, Inferno, Rainbow, Retro Wave, Galaxy, Karaoke, Clean White.
  * Fonts: Normal (Minecraft), Clean (Unifont), Galactic, Illager, Poppins Bold/Medium/Light.
  * Case, colour modes, 7 colour slots with RGB sliders and a hex box, outline, glow, shadow, backdrop, movement, particles, and how many lines to show.
  * Up to 12 saved looks.
  * **Soft halo**, **Word pop** and **Blur in** (all on by default):
    * *Soft halo* puts a soft dark glow (the Outline colour) around the letters, so they read well on bright sky and water.
    * *Word pop* makes the word being sung lift and grow a little, easing in and back down. The rest of the row makes room for it.
    * *Blur in* makes lines come into focus as they appear and soften as they leave.
    * *Glow* is now a real soft glow around the letters, not a bigger copy behind them.
    * The karaoke colour now slides smoothly across each letter instead of jumping a letter at a time.

    ![Neon Pink with glow](screenshots/neon-glow.png)
* **Position:**
  * A side view, plus Close/Medium/Far shortcuts.
  * Distance (3–80 blocks, default 40), size (30–400%, default 200%), height, left/right, lean (default 6°), line spacing and wrap width.
  * Arrangement: **Scatter** (default), Trail or Straight. Follow: Fixed, Smooth or Always ahead.
  * **Fixed** drops each line into the world in front of you at the moment it starts being sung, and it stays there while you walk on. Lines that are coming next travel with you until their turn, so you never walk past a line before it is sung.

    ![Fixed after walking 30 blocks](screenshots/fixed-after-walking.png)
  * *Place here*, visible through terrain, same size at any distance.

**How Distance works.** With *Same size at any distance* on (the default), the lyrics are scaled so they always look the same size, so Distance only moves them nearer or farther in the world: it changes how they slide against hills when you move and what can stand in front of them, not how big they look. Turn *Same size at any distance* off and Distance also changes the size: at 20 blocks the text looks twice as big as at 40, at 80 half as big (between 0.5× and 3× of the 40-block size). The menu says this when you move the slider, and the side view shows it.

The **Cinema** look uses Poppins Bold in capitals. Coming words are `#B9C6E8`, sung words are white, there is a thin `#0A1230` outline, and lines fade in and out. In the **Scatter** layout:
* No two lines in a row land in the same third of the screen.
* Lines stay inside 8–92% across and 8–55% down from the top.
* Placement is seeded by the song and line number, so a replay or seek looks the same.
* Lines tilt up to the Lean setting and don't overlap.

## Sync

* **One master clock.** For your own songs that is the sound card's playback position minus its latency. Silent songs use a wall-clock timer, and Spotify uses the smoothed Spotify clock. Frame and tick deltas are never added up, so low FPS, low TPS, lag spikes and pauses can't make the lyrics drift.
* **Smoothing.** Between clock readings the position is interpolated with `System.nanoTime()`. Rate correction is at most 2%, and there are no jumps over 40 ms except real seeks.
* **Line lookup.** The current line is found by binary search. The audio buffer is about 120 ms.
* **Animation timing** (all in ms):
  * Reveal: 35% of the line, clamped to 180–700.
  * Typewriter: finished by 60% of the line.
  * Fade-out: 350.
  * Minimum display: 600.
  * Instrumental gaps: lyrics hide after a 4 s hold.
  * Lead-in: 220 (adjustable 0–600).
* **Fixing timing.** If one song is early or late, use the per-song offset (±50 ms). If all songs are, use *Audio latency fix* (for example with Bluetooth headphones).

## If something goes wrong

Every part of the mod (sky, HUD, audio, network, Spotify, menu and so on) runs inside a guard. If one part fails, its full stack trace goes to `config/skylyrics/errors.log` and a red **Problem: …** line appears at the bottom of the menu. Only that part is switched off, and clicking the line switches it back on.

* **No sound:** press *♫ Test sound* in the Player tab. If you hear nothing, check your system output device. "Follow Minecraft's volume" is off by default, because with it on and Minecraft's Music slider at 0 your songs are silent.
* **Water over the lyrics:** fixed. Minecraft draws entities before water, and see-through text can't block anything, so water painted over the lyrics (bluish and dull) or hid them completely when the water was between you and them. Sky Lyrics now draws the lyric text itself, right after the water, with the same maths as Minecraft's text displays. With *Improved Transparency* on, the text is drawn scaled toward the camera instead (identical on screen), because that setting mixes water in later by depth. The text display entities still exist; if this drawing ever fails, it switches itself off and the game draws them as before. Shader packs (Iris) keep the game's own drawing.

  ![water between you and the lyrics, before](screenshots/water-without-fix.png) ![after](screenshots/water-with-fix.png) ![with Improved Transparency](screenshots/water-improved-transparency.png)
* **Lyrics hidden by the world:** keep *Visible through terrain* on, or move the lyrics closer. Text in chunks that aren't loaded can't be drawn, so the mod pulls those lines closer and scales them so they look the same size.
* **Poppins missing:** if the font doesn't load, the menu says so and the normal font is used.
* **Spotify lyrics don't appear:** the Spotify *desktop app* must run on this PC (not the web player). Play a song, then check the status card on the Spotify page of the menu.
* **Spotify account "refused access":** add your account under *User Management* on your app's page. "Spotify wants Premium" means the account that made the app needs Premium (Spotify's rule since February 2026). The no-login mode works without it.

## Build from source

Running Gradle needs **JDK 25 or newer** (Loom 1.18.4 requires it). The mod itself targets Java 21.

```
build.bat            (Windows)        ./build.sh            (macOS / Linux)
build.bat nomp3      without MP3       ./build.sh nomp3
build.bat test       tests only        ./build.sh test
```

The jar ends up in `build/libs/skylyrics-1.0.0.jar`. `-Pwith_mp3=false` (the `nomp3` option) leaves out the bundled JLayer MP3 decoder (LGPL), which makes the jar smaller; .mp3 files are then listed as unplayable.

Tech: Fabric Loom 1.18.4 (remap plugin), Mojang mappings and no mixins. The text uses vanilla `Display.TextDisplay` entities added on the client only, with their own entity id range starting at −1 900 000 000. Their text is drawn by Sky Lyrics through Fabric's world render events (after water, with the current frame's camera); see `TextDraw.java`.

## Performance and other mods

**Cost.** Placing the sky text costs about **0.07–0.10 ms per frame**, and drawing it about **0.1 ms**, or **0.2–0.3 ms** with Soft halo, Word pop and Blur in on (measured in the real client, Cinema, 5 lines; the soft effects are built from faint copies of the text, because Minecraft's text shader throws away anything fainter than 10%). Switch the three effects off in Looks if you need every bit of speed. Placing took 0.13 ms before it was optimized. The text of a line is only rebuilt when it actually changes (a new word lit, a fade step), placement is cached per song line, and nothing is allocated per frame in the hot paths. Turn on the sync debug overlay to see the live number (`sky … us/frame`).

**Tested together** in the real client (`./gradlew runClientGameTest -Pcompat=true`, all checks passed):

| Mod | Version | Result |
|---|---|---|
| Sodium | 0.8.15-beta.2 | Works. Sky Lyrics asks the game "is this part of the world drawn", which Sodium answers itself, so it follows Sodium automatically. |
| Sodium Extra | 0.9.6-beta.2 | Works |
| Lithium | 0.21.4 | Works |
| FerriteCore | 8.2.0 | Works |
| ImmediatelyFast | 1.14.3 | Works |
| EntityCulling | 1.12.2 | Works, with a hook (below) |
| MoreCulling | 1.6.2 | Loads and runs, no visible effect on the lyrics |
| Dynamic FPS | 3.11.6 | Works |
| C2ME | 0.4.0-alpha.0.28 | Loads and runs |
| Iris | 1.10.8 | Works with and without a shader pack (below) |

* **EntityCulling** hides entities that are behind blocks. With its *forceDisplayCulling* option on, it hid 16 of the 20 lyric entities under a stone roof. Sky Lyrics now marks only its own text as "keep visible" while *Visible through terrain* is on, and then 0 were hidden. The hook is found at runtime, so there is no hard dependency, and if EntityCulling ever changes, the hook switches itself off.

  ![roof without the fix](screenshots/compat-roof-entityculling-without-fix.png) ![roof with the fix](screenshots/compat-roof-entityculling-with-fix.png)
* **Iris shader packs** draw their own sky and clouds over see-through text, which cut the lyrics into pieces. While a shader pack is on, Sky Lyrics draws normal text instead (a roof then hides it, like any object) and blends the colours toward the sky colour so it still looks soft. The Position tab says so. Tested with Complementary Reimagined:

  ![Iris with Complementary Reimagined](screenshots/compat-iris-shaderpack.png)

To repeat these runs: `-Pcompat=true` (the mods above without Iris), `-Pcompat=iris` (plus Iris), `-Pcompat=shaders` (plus Iris and Complementary Reimagined). The mods are downloaded from Modrinth into the test run folder only, never into your own `.minecraft`.

## Privacy

The mod goes online only when you ask:
* Pressing Play on a song without lyrics (can be switched off)
* Searching
* Jamendo downloads
* Spotify, while following is on: LRCLIB lyrics lookups for the song and, with an account, the Spotify Web API. The no-login mode talks to the Spotify app on your own computer, not the internet.

Checking whether the Spotify app is open only looks at the process list on your computer. There are no analytics and no account, and nothing is sent to the Minecraft server. Requests use the User-Agent `SkyLyrics/1.0`.

## Testing status

`./gradlew test` runs 75 unit tests (one of them reads your real Spotify app when it is open on Windows; it sends no commands). `./gradlew runClientGameTest` starts the real client, makes a test world, presses the keys, clicks the menu and takes screenshots into `build/run/clientGameTest/screenshots/`.

## What was verified, and what was not

**Ran in the real Minecraft 1.21.11 client** (Fabric client game test, `./gradlew runClientGameTest`, 854×480 window, GUI scale 2):

* The mod loads, and no part is switched off.
* The **Ä key binding** opens the menu and closes it again. The menu does not pause the game.
  The panel is 132 of 240 GUI pixels tall (55%) and sits above the hotbar.
* **All four tabs** render. The Poppins live preview renders.
* A **real mouse click** on "Try it in the sky" starts the demo and switches to Peek.
* **Lyrics in the sky:**
  * 5 lines are drawn with 25 client-side `TextDisplay` entities (main text plus outline copies).
  * **Nothing is added to the server world.** Poppins loads, and the visible-section fallback warning did not trigger.
  * Scatter, Trail, Cream Pixel and distance 10 were all screenshotted.
  * Lyrics stay in view after turning 140° (Smooth follow).
  * **Reset button:** the lyric text was removed (3 lines, 0 entities left) and came back by itself a moment later.
  * **Fixed follow while moving:** after teleporting 30 blocks forward, the next sung line appeared 36 blocks ahead of the player, and the line already sung stayed where it was placed (moved 0.29 blocks, from its gentle float animation).
  * **Water:** a water wall behind the lyrics (60 blocks) and one between you and them (25 blocks; the lyrics are at 40), each screenshotted with the fix off and on, and the second also with *Improved Transparency*. Also checked with Sodium and the other performance mods. Pictures are under *If something goes wrong*.
  * Karaoke colouring and the sync debug overlay work.
  * **Soft halo, Word pop, Blur in, soft Glow:** screenshotted (Cinema and Neon Pink with glow); the popped word keeps its spacing.
  * **Distance slider:** with *Same size at any distance* off, the biggest line at 20 blocks measured 0.747 of the screen against 0.373 at 40 (ratio 2.00). With it on, the size stayed the same.
  * The outline copies sit behind the main text. (Before this fix the dark outline could be drawn on top of the letters, visible in older screenshots.)
* **With 9 performance mods and with Iris** (see *Performance and other mods*): all checks passed in each run.
* **Playback:**
  * A lyrics-only `.lrc` plays on the silent timer.
  * A **WAV file goes through the real sound device**. Volume was 0 so the test is silent, and the audio clock advanced 996 ms in 20 ticks.
  * Stop clears the sky, and leaving the world clears it too.
  * `errors.log` stayed empty.
* **Spotify without login** (Windows 11, real Spotify desktop app with a paused song):
  * A **real mouse click** on *♪ Show Spotify lyrics* started following. No login or Client ID existed.
  * The song (Kali Uchis, "After The Storm (feat. Tyler, The Creator & Bootsy Collins)", paused at 0:40 of 3:27) was read inside Minecraft within a second.
  * LRCLIB returned synced lyrics (67 lines) after the "(feat. ...)" part was removed, and they were drawn in the sky.

  ![following Spotify](screenshots/spotify-following.png)

Screenshots from that run are in `docs/screenshots/`.

**Automated tests (75, all passing):**
* LRC parsing (tags, offset, several timestamps, word timing, bad input) and binary search.
* Clock accuracy within 50 ms at 5 FPS, 144 FPS, with hitches and 4 TPS, and with pauses and seeks. Rate correction ≤2% with no jumps.
* Spotify clock slew and seek detection.
* Distance: with *Same size* off, 20 blocks looks twice as big as 40; with it on, the size stays the same.
* Scatter rules: range, never the same third twice, determinism. Visible lines never overlap at 100–200% on 16:9, 16:10 and 21:9.
* Reveal, minimum display, gap hiding, 4–5 lines, current line biggest.
* The whole menu driven by simulated mouse and keys:
  * Tabs, chips, toggles, slider drag and wheel.
  * Typing, Ctrl+V, Esc behaviour, Peek, presets, the hex box, the 12-look limit.
  * Drag and drop, the problems line.
  * Every tab at 8 screen sizes.
* Config migration from v1 to v5 (v5 switches Spotify to Automatic), broken or missing config, value clamping.
* The Spotify page: one click follows without login; the account guide copies the redirect URI, opens the Create app page and picks a Client ID out of the clipboard (once); Automatic mode choice, friendly error texts, title clean-up, Spotify process names.
* The library: matching, No audio, .flac/.m4a notes.
* The WAV decoder at 8, 16 and 24 bit, including seek.
* Spotify JSON for track, ad, podcast, local file, 204, 401, 403, 429 and Retry-After. PKCE against the RFC 7636 test vector, the authorize URL, token store and Disconnect.
* LRCLIB parsing and the ±3 s matcher, the Windows media-session parser, and the player controller (silent timer, offset, line jumps, pause).

**Not verified. Please test these yourself:**
* **Hearing** music. The in-game test played audio at volume 0, so the sound device path works but nobody listened to it.
* **Ogg and MP3 decoding** were compiled, but no real .ogg or .mp3 file was played (only WAV).
* **Spotify controls** (play, pause, skip, seek) were **not** pressed, so your real Spotify was not touched. The Windows commands are the standard media-session calls, but untested.
* **Spotify while playing**: only a paused song was followed. Smooth following of a playing song, song changes and ads were not seen live.
* **Spotify account mode**: no Spotify developer app or account login was used. The 3-step guide was not tried on Spotify's real dashboard, and the clipboard pick-up was tested only in the simulated menu. Login, token refresh, the Web API and its Premium/5-user rules are untested against Spotify's servers.
* **macOS (AppleScript) and Linux (playerctl)** readers were not run.
* **Jamendo over the network**: only its JSON parsing was tested, no live requests. LRCLIB was called live once (for the Spotify song above).
* **Multiplayer servers** (DonutSMP or others): only a singleplayer world was used. The mod sends nothing to servers by design, but this was not tried on a server.
* Everything else that was not exercised in the run above:
  * Drag-and-drop from the real OS (only simulated).
  * Glow and particle looks in the real renderer, and other presets than Cinema and Cream Pixel.
  * Shader packs other than Complementary Reimagined, and walking or flying around with the mods on (the runs stood still).
  * ModernFix and Krypton (no 1.21.11 version was available to test).
  * Different keyboard layouts. On a Nordic layout Ä should be the apostrophe-position key, but this was only tested with the GLFW key code.
  * Lyric timing as **felt** against real music.
* The Trail arrangement at the default 200% size pushes the oldest line partly off the top of the screen.

## Credits and licences

Sky Lyrics is MIT © 2026 7r3nnie (on discord). It bundles the Poppins font (SIL OFL 1.1) and JLayer (LGPL 2.1, optional). See `THIRD_PARTY_LICENSES.md`.
