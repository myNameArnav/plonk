# Plonk

A small video player for Android TV and Google TV that other apps on your network control. It has no library, browser or accounts: an app sends it a link, and it plays.

![Plonk's controls over a video, with chapters on the timeline](docs/player.jpg)

It speaks [FCast](https://fcast.org) version 4, an open protocol, so it isn't tied to any one app. It uses the TV's own video decoders and needs only OpenGL ES 2, so it also runs on older TVs.

## What it does

- Plays files, HLS and DASH with whatever video and audio formats your TV can decode.
- Shows text and image (PGS) subtitles, and styled ones (ASS) as their author made them, from the file or added by the sending app.
- Asks on the TV the first time a device wants to play something, then remembers it.
- Turns the screen on and opens by itself, also after a restart. A TV in deep standby may need [Wake-on-LAN](docs/setup.md#when-the-tv-is-asleep) from the sending app.
- Works with the TV's remote: pause, seek, choose audio and subtitles, and change the speed or picture size.
- Lets you change the subtitles' size, height, font, colour, edge and background, and remembers it.
- Remembers the audio and subtitle languages you last chose on the TV.
- Has a night mode that evens out loud and quiet scenes, and can make voices clearer.
- Shows subtitles for a moment when you skip back to hear something again.
- Shows what is next in a queue, and stops when nobody seems to be watching or a sleep timer ends.
- Offers to skip intros and recaps when the file or the app marks them, or skips them by itself, and shows chapters on the timeline.
- Can skip end credits too, when something is next in the queue.

If the TV can't decode a video, Plonk says so and tells the sending app, which can then convert it.

## Install

1. Download the APK from the latest release.
2. Install it on the TV, with a file manager or `adb install plonk.apk`. It needs Android 8 or later.
3. Open Plonk once. After that it runs in the background and starts with the TV.

On Android 10 and later, Plonk also needs permission to open by itself. See [setup and problems](docs/setup.md).

To update, install the newer APK over the old one. Your allowed devices are kept.

## Use

Pick the TV in an app that supports FCast 4, then choose **Allow** on the TV. [How access works](docs/security.md)

## Build

Needs Java 21 and the Android SDK.

```
./gradlew testDebugUnitTest lintDebug assembleDebug
```

[Making a release](docs/releasing.md)

## AI disclosure

Plonk's code, tests and documentation were written almost entirely by AI coding agents (Claude), directed by its maintainer. It is tested on a real TV, but nobody has independently reviewed its security.

## Licence

MIT. The FCast message definitions in `app/src/fcast` are © FUTO, also [MIT](app/src/fcast/LICENSE). The APK includes [other open-source libraries](THIRD-PARTY.md). Plonk is independent and not affiliated with FUTO.
