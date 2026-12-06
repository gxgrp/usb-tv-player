# USB TV Player

Plays videos and music from a USB drive on a 64-bit Android TV or TV box, with the remote only.

## Use

1. Plug in the USB drive and open **USB Player**. With one drive, it opens straight away; it also reopens the last folder you played from.
2. Go to a folder. At the top:
   - **Play videos**: every video in the folder, in name order (2 before 10). Goes back to the folder after the last one.
   - **Shuffle videos**: the same videos in random order.
   - **Shuffle all folders**: the videos in this folder and every folder inside it, in random order. Shown when folders inside have videos.
   - **Stop after 5**: playing videos stops after that many have played to the end (skipped ones don't count). Press OK to change it: 1 to 10, or Don't stop. Music isn't affected.
   - **Play music**: every song in the folder, in name order, starting over after the last one. The screen stays black.
3. Or pick a file to start from it.

Remote keys while playing:

| Key | Video | Music |
|---|---|---|
| OK | Pause / play | Pause / play |
| Left / Right | Back / forward 10 s | Previous / next song |
| Up / Down, Channel +/-, ⏮ ⏭ | Previous / next video | Previous / next song |
| Back | Back to the folder | Back to the folder |

Any key shows the name and time for a few seconds; on music the screen goes black again after that.

Plays MP4, MKV, WebM, MOV, AVI, TS, FLV, MPG videos and MP3, FLAC, M4A/AAC, OGG/Opus, WAV music. AC3, E-AC3, DTS and TrueHD sound is decoded in software when the TV can't.

## Install

Download `usb-tv-player-*.apk` from [Releases](../../releases), copy it to the USB drive, and open it with the TV's file manager (allow installing from unknown sources when asked). The app is built for 64-bit ARM only (`arm64-v8a`): on a TV that runs 32-bit Android, installing fails with "App not installed".

## Build

JDK 21 and the Android SDK (platform 36):

```
./gradlew assembleRelease
```

Without signing variables the release APK is signed with the debug key. A tag `v*` makes GitHub Actions build a signed APK and attach it to a release; the key comes from the repository secrets `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.
