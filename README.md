# USB TV Player

Plays videos and music from a USB drive on a 64-bit Android TV or TV box, with the remote only.

## Use

1. Plug in the USB drive and open **USB Player**. With one drive, it opens straight away; it also reopens the last folder you played from.
2. Go to a folder. At the top:
   - **Continue**: carries on with the video where playing in order stopped last time, at the place it stopped. Shown after you've left a folder's videos part way. The video you played last, shuffled or not, has a Continue in its folder and in every folder above it (`Continue: Season 2 › Episode 5`).
   - **Play videos**: every video in the folder, in name order (2 before 10). After the last one, the next folder beside it that has videos (`Season 2` after `Season 1`) starts in 10 seconds, where its own Continue would; press OK to start it now, or Back to stop. With no such folder, goes back to the folder.
   - **Shuffle videos**: the same videos in random order.
   - **Shuffle all folders**: the videos in this folder and every folder inside it, in random order. Shown when folders inside have videos.
   - **Stop after 5 videos**: playing videos stops after that many have played to the end (skipped ones don't count). Any key while playing shows which of them is on (3 of 5). Press OK to choose 1 to 10 videos, 15 min to 2 hours, or Don't stop. A time counts from when you start, paused or not, and stops even part way through a video, which then continues there next time. Music isn't affected.
   - **Screen on**: press OK to switch to **Screen off**, and videos then play with the screen black, sound only, like music. The choice lasts for this app session; a fresh launch starts with the screen on.
   - **Play music**: every song in the folder, in name order, starting over after the last one. The screen stays black. Starts with the song you were on last time, from its beginning; the button then names it.
   - **Shuffle music**: the same songs in random order.
3. Or pick a file to start from it. A video left part way shows where it stopped, and the one Continue starts shows **Next**; the song Play music starts with shows **Last**.

A video you leave part way starts where you left it next time, whichever way you play it. Press Up to go back to its start.

Remote keys while playing:

| Key | Video | Music |
|---|---|---|
| OK | Pause / play | Pause / play |
| Left / Right | Back / forward 10 s | Previous / next song |
| Up, Channel +, ⏮ | Start of the video; again for the previous video | Previous song |
| Down, Channel -, ⏭ | Next video; on the last one in name order, the next folder | Next song |
| Menu | Options panel | Options panel |
| Back | Back to the folder | Back to the folder |

Menu opens an options panel on the left, in a folder or while playing. Up / Down pick a row, OK or Left / Right change it, Back or Menu close it; it closes by itself after 10 s without a key.

- **Screen**: on or off, as the folder's Screen button. Videos only.
- **Auto stop**: as the folder's Stop after button. While playing, it counts from when you change it. Videos only.
- **Shuffle**: while playing, shuffles the rest of the folder after the file playing, or puts it back in name order. The file playing carries on.

Screen and Auto stop changed while playing are kept for next time, as the folder's buttons.

The app shows Chinese (U盘播放器) when the TV is set to Chinese, English otherwise.

System folders on the drive (`LOST.DIR`, `Android`, `System Volume Information`, `$RECYCLE.BIN` and the like) are left out.

Any key shows the name and time for a few seconds, and while paused the keys too; on music and with the screen off, the screen goes black again after that.

A video that fails part way carries on: with the software decoder if the TV's own fails, or a little further on if a part of the file is damaged or can't be read. Only when that doesn't help does the next one start.

Plays MP4, MKV, WebM, MOV, AVI, TS, FLV, MPG videos and MP3, FLAC, M4A/AAC, OGG/Opus, WAV music. AC3, E-AC3, DTS and TrueHD sound is decoded in software when the TV can't.

## Install

Download an APK from [Releases](../../releases), copy it to the USB drive, and open it with the TV's file manager (allow installing from unknown sources when asked).

- `usb-tv-player-*-64bit.apk` for TVs that run 64-bit Android (`arm64-v8a`).
- `usb-tv-player-*-32bit.apk` for TVs that run 32-bit Android (`armeabi-v7a`), such as the 雷鸟 R625C. Many TVs run 32-bit Android on a 64-bit chip: if the 64-bit APK fails to install, use this one.

## Build

JDK 21 and the Android SDK (platform 36):

```
./gradlew assembleRelease                      # 64-bit
./gradlew assembleRelease -Pabi=armeabi-v7a    # 32-bit
```

Without signing variables the release APK is signed with the debug key. A tag `v*` makes GitHub Actions build a signed APK and attach it to a release; the key comes from the repository secrets `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.
