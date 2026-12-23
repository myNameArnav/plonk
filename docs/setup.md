# Setup and problems

## Android 10 and later

Android stops apps from opening their own screen from the background unless you allow it. Plonk's screen shows a button for this when it's needed. Some TVs have no settings page for it. In that case, allow it from a computer:

```
adb shell appops set app.plonk.tv SYSTEM_ALERT_WINDOW allow
```

Without it, videos only play while Plonk is open.

## The remote

| Key | Does |
|---|---|
| OK, Play/Pause | Pause or play |
| Left, Right | Back or forward 10 seconds. Hold to go faster |
| Up, Down | Show the controls, then move to audio and subtitles |
| Next, Previous | Move through a queue |
| Back | Hide the controls, then close the video |

## Problems

- **"Another app is using port 46899":** another FCast receiver is installed. Remove or stop it. Plonk keeps trying.
- **An app can't find the TV:** both must be on the same network. Some guest networks keep devices apart. You can also type in the address shown on Plonk's screen.
- **"This TV can't play this kind of video":** the TV has no decoder for it. Many TVs can't play 10-bit H.264 or AV1.
- **No sound:** Plonk shows a line above the controls when the TV can't decode the sound. Try another audio track.
- **An older app doesn't connect:** Plonk needs FCast version 4.
