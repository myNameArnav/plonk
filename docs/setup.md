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
| Left, Right | Back or forward 10 seconds. Hold to go faster. Up to 30 seconds back also shows subtitles for that part |
| Up, Down | Show the controls, then move to audio and subtitles |
| Next, Previous | Move through a queue, or through chapters |
| Back | Hide the controls, then close the video |

## How subtitles look

With subtitles on, open the subtitle list and choose **Size and style**. Every change shows on the video at once, and is kept for all videos. What you don't change follows the TV's own caption settings, if they are on.

- **Styled subtitles (ASS)** look as their author made them, and you can change their size. Set **Style** to **My choice** to use your own font, colours and height instead. Signs and song effects are then shown as plain text.
- **Image subtitles (PGS)**, as on Blu-rays, are pictures. You can change their size and height, but not their font or colours.

## Languages

Plonk starts each video with the audio and subtitle languages you last chose on the TV, or without subtitles if you turned them off. Subtitles that only translate parts in another language still show, until you turn those off too. To go back to each film's own language, choose the first or main audio track of any film. What the sending app asks for goes first, and isn't remembered.

## Sound

**More → Sound** has two settings, kept for all videos. Music is left alone.

- **Night mode** makes loud scenes quieter and quiet ones louder.
- **Clearer voices** raises speech above music and effects. It works best with surround sound, where speech has its own channel.

To change the sound, Plonk has to decode it. If your soundbar or receiver normally gets Dolby or DTS as it is, it gets ordinary sound while one of these is on.

## Skipping intros and credits

Plonk offers **Skip intro** when a part is marked as one. The mark comes from the app that sent the video, or from a chapter in the file with a name like "Intro", "Opening" or "Recap". It can't find intros in files without named chapters.

Turn on **More → Auto-skip intros and credits** to skip these without asking:

- **Intros, recaps and credits with more of the film after them.** Press OK in the first seconds to go back. Plonk skips each part once, so you can still go back and watch it.
- **End credits, when something is next in the queue.** The next video starts right away, and with it anything after the credits, such as a preview, is skipped. OK doesn't go back to them. They play as usual if nothing is next, if the app doesn't want its queue to go on by itself, or if the sleep timer stops at the end of the video. They also play if you go to them yourself.

## Stopping by itself

After at least three videos and an hour and a half without anyone using the remote or an app, Plonk asks if you're still watching. **More → Sleep timer** stops after a set time or at the end of the video. Then the TV's own settings decide when it turns off.

## When the TV is asleep

Plonk turns the screen on when a video arrives. But many TVs suspend completely in standby, and then no app on them can answer. On the TV used for testing, an ordinary connection took anywhere from no time to 40 seconds to get through. After a Wake-on-LAN packet it took about 2 seconds.

If videos don't start while the TV is off:

- Turn on Wake-on-LAN or "wake on Wi-Fi" in the TV's settings, if it has them.
- Use an app that sends a Wake-on-LAN packet, or turn the TV on first.

For app developers: remember the TV's hardware (MAC) address while it's awake. When someone presses play, send the packet and keep trying to connect for a while. The packet can turn the screen on, so don't send it just to look for the TV.

## Problems

- **"Another app is using port 46899":** another FCast receiver is installed. Remove or stop it. Plonk keeps trying.
- **An app can't find the TV:** both must be on the same network. Some guest networks keep devices apart. You can also type in the address shown on Plonk's screen.
- **"This TV can't play this kind of video":** the TV has no decoder for it. Many TVs can't play 10-bit H.264 or AV1.
- **Subtitles come too early or too late:** open the subtitle list and choose **Timing**. It lasts for that file only.
- **A video isn't smooth:** **More → Playback info** shows its format, how many frames the TV shows and drops, and how much is loaded ahead.
- **No sound:** Plonk shows a line above the controls when the TV can't decode the sound. Try another audio track.
- **An older app doesn't connect:** Plonk needs FCast version 4.
- **An app can't show a file from the phone, or the phone's screen:** Plonk plays links. It doesn't support FCast's file transfer (FCompanion) or screen mirroring.
