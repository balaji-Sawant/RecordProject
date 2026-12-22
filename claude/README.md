# System Audio Recorder

A small Windows desktop app (Java Swing) that records **whatever is playing on this
computer**, such as a song, a video, a call or a speech, and saves it as a WAV or MP3 file in the folder you choose.

The window has two tabs: **Record** (described below) and **Add audio to video**, which puts a
recording onto a video. See [Add audio to video](#add-audio-to-video).

It doesn't use the microphone, so room noise isn't recorded, and it works with headphones on.
Nothing extra needs installing: no "Stereo Mix" and no virtual audio cable.

The window uses a modern light theme (FlatLaf) with colour-coded main buttons: **red** to
start recording, **slate** to stop, **amber** while paused, **green** to preview, and **blue**
to create the video.

**Light or dark:** use the **Theme** box at the top right of the window: Light, Dark, or
Match Windows (follows your Windows app colour setting). The choice is remembered.

**Effects:** the main buttons lift and darken when you point at them and press down when
clicked. The level meter moves smoothly from green to red with a peak marker, and a red dot
pulses beside the timer while recording (amber when paused). Tabs and the preview fade in.
The effects use almost no CPU when nothing is moving.

**Song details (for video work):** after each recording up to 15 minutes long, the app saves
`<song>.details.json` next to it in the background: each sung line with its start and end time,
every heard word, silences, loudness and a rough tempo. Click **Song details…** to paste a song's
lyrics: the details then hold your exact lyric lines with their times (saved as `<song>.lyrics.txt`).
Anything that later cuts a video to the song can read these times instead of listening to the song again.
It needs Python with `pip install faster-whisper`; without that the option is greyed out. It takes about
3 minutes per minute of song on an older laptop, and runs at low priority. Turn it off with
"Save song details after recording".

## Use it

1. Build once: double-click `build.bat`. This produces `target\SystemAudioRecorder.jar`.
2. Start it: double-click `run.bat` (or `java -jar target\SystemAudioRecorder.jar`).

### The .exe (no Java needed on the PC that runs it)

Double-click `package.bat`. It builds and creates:

- `dist\SystemAudioRecorder\SystemAudioRecorder.exe`: run it from inside that folder. The folder
  (~110 MB) carries its own Java and ffmpeg, so keep the whole folder together.
- `dist\SystemAudioRecorder-windows.zip` (~61 MB): to copy to another PC. Unzip anywhere
  and run the exe; nothing to install. You can pin the exe to the taskbar or make a desktop shortcut.

The exe accepts the same no-window options, e.g.
`SystemAudioRecorder.exe --record "D:\Mp3 Song" 60 mp3`.
3. Choose **Save to folder**, then press **Start recording** and play anything.
4. Press **Stop**. The file is finished and listed under *Saved this session*. Double-click a file to play it.

While recording:

- **Pause / ▶ Resume**: stops taking sound in and carries on in the **same file** when
  resumed. Paused time isn't recorded, and the timer and auto-stop clock wait too.
- **+ New recording**: saves the current file and immediately continues into a **new file**,
  with no gap and no need to press Stop. It also resumes if paused, and restarts the timer.

Options:

- **File name starts with**: files are named `<prefix>_yyyy-MM-dd_HH-mm-ss.wav` (or `.mp3`).
- **Save as**: **MP3** (the default) with a quality choice: 128 kbps (~1 MB/min),
  192 kbps (~1.4 MB/min, default), 256 or 320 kbps (~2.4 MB/min). Or **WAV**, lossless,
  about 11 MB per minute.
  For speech, 128 is plenty. For music, use 192 or higher.
- **Start a new file every N minutes**: splits long recordings into parts.
- **Stop automatically after N minutes**: stops on its own after that much recorded time
  (pauses don't count; New recording starts the count again).

The app remembers the folder and options between runs.

## Tray icon

The app puts an icon in the notification area (bottom-right, next to the clock; Windows may
tuck new icons under the **^** arrow, and you can drag it out to keep it visible):

- **Grey dot**: ready. **Red dot**: recording. **Amber with bars**: paused.
- Hover over it to see the state and the timer.
- **Click** opens the window. **Right-click** opens a menu: Show window, Start recording / Stop
  and save, Pause / Resume, New recording, Open recordings folder, Exit.

Pressing the window's **✕** now **hides it to the tray** instead of quitting, and recording
carries on. To quit, right-click the tray icon and choose **Exit**. Any recording in progress is
saved first. When a recording finishes while the window is hidden, a notification says where it was saved.

## What gets saved

- **WAV**: 16-bit PCM, at the device's own rate and channel count (on this PC: 48 kHz
  stereo), about **11 MB per minute** (≈ 660 MB per hour).
- **MP3**: constant bitrate, encoded inside the app (nothing to install). Surround devices
  are saved as their front left/right pair, since MP3 holds at most two channels.
- Quiet moments are recorded as silence, so the file's timing matches real time.
- A WAV file never grows past about 3.9 GB (≈ 5.6 hours); after that a new file starts
  automatically. MP3 has no such limit.
- Both formats are saved to disk every 2 seconds, so if the PC crashes the recording is
  still playable up to that point.

## Good to know

- It records the **default playback device**. If you plug in headphones or switch the
  default device mid-recording, it moves to the new device by itself. The same file continues
  when the new device has the same format; otherwise a new file starts.
- Windows system sounds (notifications etc.) are recorded too: it captures everything mixed
  for that device.
- On most PCs the Windows master volume and mute don't change the recording level, but
  each app's own volume (e.g. the player's slider) does. Keep the player at full volume.
- Apps that block capture (some DRM video players) may record as silence.

## Add audio to video

The second tab makes a new MP4 from a video plus a song, such as one you just recorded.
On the Record tab, select a saved file and press **Use selected in "Add audio to video" →**
to bring it straight over.

1. **Video**: choose the file (mp4, mkv, mov, avi, webm…). Its length is shown.
   **Trim video**: start / end times, e.g. `0:15` and `1:02:30.5`. Leave blank for the whole video.
2. **Song / audio**: choose the file (mp3, wav, m4a…). **Trim audio** works the same way.
   **Song starts at**: where in the (trimmed) video the song begins, e.g. `0:05`.
3. **Sound**:
   - **Remove the video's original audio**: only the song is heard.
   - **Keep the original audio and mix the song over it**: both are heard. Turn the original
     down with its slider (60% by default).
   - **Song volume** (0–200%) and **Fade the sound out over the last 2 seconds**.
   - **Final volume** (0–200%): raises or lowers the **whole finished soundtrack**, song and
     original together, after mixing. Above 100% a limiter keeps the loud parts from distorting,
     so an already-loud song gets only a little louder.
4. **▶ Preview**: watch and hear the result with the current settings **before saving**. It
   opens a player window with Play/Pause, a seek bar, the time, and a **volume slider with Mute**.
   Keys: **Space** play/pause, **Left/Right** jump 5 s, **Up/Down** volume, **M** mute. The
   preview volume only changes what you hear; the saved video uses the Song/Original volume
   sliders in the tab. Nothing is written to disk. If you change a setting, press **Preview** again to refresh it. **Esc** closes it.
5. **Save as**: proposed as `<video name>_with_song.mp4` next to the video. Press **Create video**.
   A progress bar shows how far it is, **Cancel** stops it and removes the half-made file, and
   **Play result** opens it.

Good to know:

- The finished video is as long as the (trimmed) video. A longer song is cut at the end; a
  shorter one just stops (or the original carries on, when mixing).
- If you don't trim the video, its picture is copied untouched: fast, no quality loss. If you
  trim it, the picture is re-encoded (H.264) so the cut is frame-exact. That takes about as long
  as the video plays, or less.
- ffmpeg is built into the app. The first time the tab opens, it unpacks itself (a few seconds,
  about 100 MB in `%USERPROFILE%\.javacpp\cache`).

## Testing without the window

```
java -jar target\SystemAudioRecorder.jar --record <folder> <seconds> [wav|mp3]
```

This records for that many seconds and prints the device, the file and the loudest peak (0–1).

## Requirements

Windows 10/11 (64-bit), Java 21+. Building needs Maven, which `build.bat` finds automatically.
The jar is about 37 MB because ffmpeg is inside. That ffmpeg is the GPL build: fine for your
own use, but if you ever give the app to others, its licence applies.
