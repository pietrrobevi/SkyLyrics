# Third-party components in Sky Lyrics

Sky Lyrics itself is MIT licensed (see `LICENSE`). It ships or uses the following:

| Component | Where | Licence |
|---|---|---|
| **Poppins** font (Bold, Medium, Light) by Indian Type Foundry / Jonny Pinhorn | `assets/skylyrics/font/*.ttf` | SIL Open Font License 1.1, full text in `assets/skylyrics/poppins_ofl.txt`. The font is bundled unmodified and is not sold on its own. |
| **JLayer 1.0.1** (MP3 decoder, javazoom) | nested jar inside the mod (`META-INF/jars/`) | GNU LGPL 2.1. Left out completely when built with `-Pwith_mp3=false`. JLayer is an unmodified separate jar, so you can swap it for your own build. Source: https://github.com/umjammer/jlayer (mirror of the javazoom code). |
| **STB Vorbis** (Ogg decoder) via LWJGL | comes with Minecraft, not bundled | public domain / MIT (stb), BSD-3 (LWJGL) |
| **Gson** | comes with Minecraft, not bundled | Apache 2.0 |

## Online services (only when you use them)

* **LRCLIB** (https://lrclib.net): community lyrics database with a free public API. Sky Lyrics only calls it when you press Play on a song without lyrics (can be switched off), press "Find lyrics online", search in "Lyrics only", or follow Spotify. Lyrics are © their respective owners; LRCLIB is used for personal display only.
* **Jamendo** (https://www.jamendo.com): Creative Commons music. You need your own free client id from https://devportal.jamendo.com. Each track keeps its own CC licence, which is shown while it plays. Cached tracks stay on your computer.
* **Spotify Web API**: read-only "what is playing" (plus optional playback controls with Premium). Sky Lyrics never captures, records or plays Spotify audio, never uses private endpoints or cookies, and never scrapes. You need your own Spotify app (Client ID). Use is subject to the Spotify Developer Terms: https://developer.spotify.com/terms

No music is bundled with the mod.
