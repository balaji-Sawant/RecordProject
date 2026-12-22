# System Audio Recorder: notes for Claude

User-facing docs: [README.md](README.md). All markdown for this project lives in this
`claude\` folder (the user's choice). Project root: `D:\RecordProject`.

## What it is

A Java 21 Swing app with two tabs:
- **Record**: records the system's playback (WASAPI loopback) to WAV or MP3. Audio only; the user asked for no speech-to-text.
- **Add audio to video**: puts a song onto a video with ffmpeg. The original audio can be removed or mixed,
  and the video and song can each be trimmed. Added 20 Dec 2026.

Windows 64-bit only.

## Layout

| File | Role |
|---|---|
| `src/main/java/com/systemrecorder/Main.java` | Starts the window; `--record <folder> <seconds> [wav\|mp3]` headless test mode |
| `.../wasapi/LoopbackCapture.java` | All WASAPI calls through JNA (COM vtable slots); converts to 16-bit PCM |
| `.../wasapi/ComObject.java` | Calls a COM method by vtable slot (`this` pointer prepended) |
| `.../wasapi/Hr.java` | HRESULT → exceptions; `DeviceLostException` for AUDCLNT_E_DEVICE_INVALIDATED |
| `.../record/Recorder.java` | Recording thread: device reopen, file splitting, auto-stop, pause (`setPaused`), new file (`startNewFile`), listener |
| `.../record/AudioFileWriter.java` | What the recorder writes to; `OutputFormat` picks the implementation |
| `.../record/WavWriter.java` | WAV with header sizes refreshed every 2 s; 3.9 GB cap |
| `.../record/Mp3Writer.java` | CBR MP3 via jump3r 1.0.5 (pure-Java LAME port, LGPL), flushed every 2 s; >2 ch → front L/R |
| `.../ui/MainWindow.java` | Swing UI; settings kept in `java.util.prefs`; ✕ hides to tray when a tray exists |
| `.../ui/VideoAudioPanel.java` | "Add audio to video" tab; `setSong(Path)` is used by the Record tab's "Use selected…" button |
| `.../video/FfmpegTools.java` | Finds ffmpeg/ffprobe: bundled (org.bytedeco ffmpeg 7.1.1-1.5.12, GPL) via `Loader.load`, else PATH; `probe()` |
| `.../video/MergeSpec.java` | All merge options + `problem()` validation |
| `.../video/MergeRunner.java` | Builds the ffmpeg command, reads `-progress pipe:1`, cancel, copy→re-encode retry |
| `.../video/PreviewCommands.java` | Preview ffmpeg commands: raw BGR 640×360@25 frames / s16le 48 kHz stereo to pipes, same filters as saving |
| `.../ui/PreviewPlayer.java` | Preview dialog: two ffmpeg pipes, Java Sound line, wall clock started on the first sound; pause/seek = restart at a position |
| `.../video/TimeText.java` | "1:02:30.5" ⇄ seconds; `ff()` formats with a dot whatever the locale |
| `.../ui/Theme.java` | Look and feel: FlatLaf 3.6.1 Light/Dark/"Match Windows" (pref `themeMode`), blue accent, colour constants and `filled()`/`plain()`/`muted()`/`danger()`/`textColor()` helpers. All UI colours live here |
| `.../ui/fx/Animator.java` | One shared 16 ms Swing timer for every effect; runs only while something animates, stops itself when idle |
| `.../ui/fx/FancyButton.java` | Coloured pill button: eases darker + soft shadow + 1 px lift on hover, presses down on click. With no fill it is a normal FlatLaf button |
| `.../ui/fx/LevelMeter.java` | Green→amber→red meter, fast rise / slow fall, peak marker that holds ~1 s. Bar is pre-drawn into screen-resolution images and copied each frame |
| `.../ui/fx/PulseDot.java` | "On air" dot by the timer: breathing red with a glow ring while recording, steady amber when paused |
| `.../ui/fx/FadeLayer.java` | Fade + 10 px slide-in for tab switches and the preview, done on a snapshot in the glass pane for 220 ms |
| `.../ui/TrayController.java` | Tray icon (drawn in code at the tray's size: grey/red/amber), tooltip timer, AWT popup menu |

## Build, run, test

- No `mvn` on PATH. Use `build.bat`, or
  `C:\Users\Admin\.m2\wrapper\dists\apache-maven-3.9.16\56ba1f9f\bin\mvn.cmd -q -B package`.
  Output: `target\SystemAudioRecorder.jar` (shaded, with JNA 5.17.0 and jump3r inside).
- If the build fails, don't run the old jar with 4 args: it doesn't recognise them and opens the window, so the test hangs.
- To check an MP3, decode it: `java -cp target\SystemAudioRecorder.jar de.sciss.jump3r.Main --decode in.mp3 out.wav`.
- Cheap real test: start a background job that speaks via `System.Speech` after 3 s, run
  `java -jar target\SystemAudioRecorder.jar --record <scratch dir> 12`, then check the
  loudness per half second in the WAV. Expect silence, then speech, then silence, and `maxPeak` near 1.
  First verified 20 Dec 2026: Speakers (Conexant ISST Audio), 48 kHz, 2 ch, float.
  MP3 verified the same day: decoded back, same silence/speech/silence pattern, 192 kbps ≈ 268 KB / 11.4 s.

## Things that look odd but are needed

### ffmpeg (Add audio to video)
- **No `apad` anywhere.** `apad` together with x264 re-encoding makes ffmpeg 7 stall mid-file
  (at ~0.1 CPU; found by bisecting on 20 Dec 2026). A song shorter than the video simply ends early.
- **The song is trimmed with `atrim` in the filter, not `-ss` on input.** Input-seeking the
  song while mixing with `amix` also stalled. The video *is* cut with input `-ss`/`-t`, which is fine.
- **Preview shares the save's filters**: `MergeRunner.inputs()` and `audioGraph()` are used by both,
  so what you preview is what gets saved. `MergeSpec.startingAt(p)` shifts the trims, song position and fade
  for seeking (`previewFrom` tracks the shift, so the fade lands right). Checked 20 Dec 2026: preview sound
  matched the saved file per half second, also from 3 s in; 150/150 frames; a still frame takes ~0.2 s.
- **Preview volume** is applied in software (`applyGain` on the 16-bit samples before `line.write`),
  using a squared curve, so it works on every sound device. It is saved in prefs as `previewVolume` (default 80)
  and never touches the saved file. The seek bar, play button and volume slider can't take keyboard focus
  on purpose: a focused JSlider swallows the arrow keys, which caused the first test failure.
  Verified by recording the system sound while the preview played: 100% → RMS 4694, 30% → 421 (=0.09), mute → 0.
- PreviewPlayer kills its ffmpeg processes on close. `MainWindow.exit()` calls `closePreview()` first,
  because `System.exit` would otherwise leave them running.
- **Final volume** (`MergeSpec.finalVolume`, added 20 Dec 2026 at the user's choice of "overall volume"):
  `volume=X` after the mix and before the fade. When X > 1, `alimiter=limit=0.95:level=0` follows;
  `level=0` matters, because alimiter's default auto-level would change the loudness by itself.
  Verified: 50% → RMS exactly half; 200% on a recording peaking at 93% → louder with peaks held at 94%.
  The 14-argument MergeSpec constructor means final 100%, not a preview.
- Untrimmed video uses `-c:v copy`; trimmed video uses libx264 (frame-exact). If copy fails, it retries with re-encoding.
- The output's `-t` sets the length. amix uses `duration=longest`, so whichever input runs longer keeps playing.
- If ffmpeg ever hangs again, run the exact command by hand with a timeout. `bisect.py`-style
  "drop one option at a time" found the cause in minutes. The user sometimes runs their own ffmpeg
  jobs (winget ffmpeg 9.0.2, YouTube videos). When killing a stuck ffmpeg, only touch ones whose path contains `.javacpp`.
- Engine test: a throwaway `MergeTest.java` generated a testsrc+sine video and merged it twice
  (replace, then mix+trims+fade). Checked by RMS per half second and the first frame's counter digit.

### Recording

- **The silence render stream** in `LoopbackCapture`: loopback delivers *no packets* while
  nothing plays, so without it the quiet parts would be dropped and the file would come out
  shorter than real time. Playing silence on the same device keeps the clock running. Don't remove it.
- **GUID → PROPERTYKEY**: copy `guid.write(); guid.getPointer().getByteArray(0,16)`.
  `GUID.toByteArray()` uses text byte order, and with it the device name lookup quietly failed.
- All COM calls happen on the recorder thread, which calls `CoInitializeEx(MTA)` first.
- PROPVARIANT is read as 24 bytes (64-bit layout); the string pointer is at offset 8.
- The output is always converted to 16-bit PCM, for small files that every player can open.
- **While paused, capture keeps pumping into a discard sink.** If pumping stopped, WASAPI's
  1 s buffer would overflow and a burst of stale audio would land in the file on resume.
- The format preference key is `outputFormat`, not `format`. It was renamed on purpose so a WAV
  choice saved before MP3 existed doesn't override the MP3 default (the user asked for MP3).
- Pause/new-file were tested with a throwaway script (`java -cp target\SystemAudioRecorder.jar PauseTest.java`)
  that drives `Recorder` directly: 3 s on, 3 s paused, 3 s on, new file, 3 s. Result: 5.7 s + 3.05 s MP3s.
- **Only Exit (tray menu) quits** when a tray exists; ✕ just hides. Without a tray
  (`SystemTray.isSupported()` false) ✕ quits as before. `exit()` waits up to 5 s for the file to finish.
- Tray menu labels are plain ASCII: AWT `MenuItem` doesn't render ●/■/▶ reliably.
- The notification header says "OpenJDK Platform binary", because Windows names the sender by the
  exe (java.exe). Changing it needs a native launcher (jpackage), which isn't built.
- To check the icons without the tray, `draw(Dimension, State)` can be called by reflection and saved to a PNG.
- Rebuilding while the user has the app open does replace the jar, but their running window then
  has stale code. Tell them to restart it. Never stop their javaw process yourself.

## Song details (added 22 Dec 2026)

The user asked for this because other Claude sessions spent 5–10+ minutes re-transcribing each song (whisper) before
making a video of it. Now the recorder writes `<song>.details.json` once, and the sessions read it (memory note
`song-details-files`).

- `src/main/resources/song_details.py` does the work (Python 3.12 + faster-whisper "small", int8, CPU). It is
  packed in the jar; `details/SongDetails.java` copies it to `%LOCALAPPDATA%\SystemAudioRecorder\` and runs
  `python -I -X utf8 song_details.py <song> --lang <code> [--force] [--max-minutes 15]`, one job at a time on a
  daemon thread. It reads `STEP` / `PROGRESS` / `DONE` / `SKIP` lines from stdout. The script sets itself to BELOW_NORMAL priority.
- Python is found as `%LOCALAPPDATA%\Programs\Python\Python3*\python.exe`, then `python`, then `py`. It must import
  `faster_whisper, av, numpy`. If none does, the checkbox and the button are disabled (tooltip says why).
- UI: Record tab checkbox "Save song details after recording" (pref `songDetails`, default on) + Language
  (`songLanguage`: Detect/Marathi/Hindi/English). After Stop, every saved file is queued with a 15-minute limit.
  **Song details…** opens `SongDetailsDialog`: song path (typed paths load their lyrics too, so Create never wipes
  them), lyrics box (Nirmala UI font: Segoe UI has no Devanagari), language, "Listen again" (`--force`). The status
  shows on the second line under the list.
- Lyrics (`<song>.lyrics.txt`) are matched to the heard words by a global letter alignment (`align()`, numpy
  Needleman-Wunsch on folded letters: ळ=ल, ण=न, long=short vowels…). Headings (मुखडा, कडवे…, [Chorus], 🎵 lines)
  are sections, not lines. Unheard lines get `estimated: true`. A rerun with new lyrics reuses the saved words
  (seconds), also when the song was renamed (matched by `size_bytes`).
- Measured on this i5-6300U: beach song 2:05 → 6 min, 44 lines, 2–3 unsure; an 11 s clip → 22 s. Lessons, don't undo:
  - `beam_size=1` was 2x faster but lost half the words and produced junk.
  - Without `temperature=[0, 0.4]`, Whisper's retries on singing doubled the time.
  - The lyric hint is echoed back as made-up words all at one instant; `drop_collapsed()` removes them.
  - `faster_whisper.decode_audio` breaks with this PyAV, so `read_audio()` uses av directly.

## Git (added 20 Dec 2026)

- Repo at D:\RecordProject, branch `main` tracking `origin/main`. Origin is the **public** repo (the user chose to keep it public, 20 Dec 2026: never commit secrets or personal files)
  https://github.com/balaji-Sawant/RecordProject (pushed 20 Dec 2026).
- Push auth: the "Good Class" fine-grained token in Windows Credential Manager. It has no expiry and covers
  GoodClass, StudyQuiet and RecordProject with Contents read/write. A 403 on push means the token lost access,
  not that the code is wrong. There is no `gh` CLI on this PC, and the token can't create repos: the user makes new ones on github.com.
- Author is set in this repo only: Balaji Sawant, the same as the user's other repos. There is no global git identity on this PC.
- `.gitattributes` forces CRLF for `.bat`/`.cmd`; everything else is stored LF.
- Ignored: target/, dist/, *.wav, *.mp3, *.mp4, IDE files.

## The .exe (added 20 Dec 2026)

- Releases: v1.0.0 (20 Dec 2026) at https://github.com/balaji-Sawant/RecordProject/releases with
  `SystemAudioRecorder-windows.zip` attached. No gh CLI here: releases are made through the REST API with the token from
  `git credential fill` (the token's Contents read/write covers releases). For a new one, bump `--app-version` in package.bat,
  run it, tag `vX.Y.Z`, push the tag, then create the release and upload the zip to the release's `upload_url`.

- `package.bat` → `build.bat`, then `jpackage --type app-image` (JDK 21) → `dist\SystemAudioRecorder\`
  (exe + trimmed runtime, ~112 MB) and `dist\SystemAudioRecorder-windows.zip` (~61 MB). `dist/` is git-ignored.
- No WiX on this PC, so there is no `--type exe`/`msi` installer. To get one, install WiX 3 and change `--type`.
- Runtime modules come from `jdeps --ignore-missing-deps --multi-release 21 --print-module-deps` on the shaded jar:
  java.base, java.desktop, java.logging, java.management, java.prefs, jdk.unsupported (JNA/javacpp need it).
  Re-run jdeps if a dependency is added, or the exe will fail with NoClassDefFoundError while the jar works.
- Icon: `packaging/app.ico`, drawn by `packaging/make_icon.py` (Pillow).
- The launcher exe starts a **child** SystemAudioRecorder.exe that owns the window. When scripting tests, find the
  window by title, and stop both processes.
- Prefs are shared with the jar build (same java.util.prefs node), so both see the same settings.
- Write .bat files with CRLF line endings: with LF, cmd misread `package.bat` ("build.bat is not recognized").
- Tested: no-window MP3 recording through the exe with PATH stripped to System32, and the window probing a video
  with the bundled ffmpeg.

## Look (added 20 Dec 2026; the user asked for "standard coloured" screens)

- `Theme.install()` runs in `Main` before any window exists; it falls back to the Windows look if FlatLaf fails.
- Button colours mean: red = record, slate = stop, amber = paused (the Pause button turns amber),
  green = preview, blue = create / play.
- Coloured buttons are styled with the FlatLaf `STYLE` client property, not `setBackground`, so they
  grey out when disabled. Their style includes `disabledBackground`: with `borderWidth:0` a disabled
  button would otherwise vanish into the panel.
- Hints use `Theme.muted(label)`, errors `Theme.danger(label)`: they reference `$App.mutedForeground` /
  `$App.dangerForeground` UI defaults that `Theme` sets per mode, so text follows a theme switch. Never
  `setForeground` with a fixed colour (it would stay light-mode grey in dark mode).
- Dark mode: a "Theme:" combo sits at the right end of the tab bar (`TABBED_PANE_TRAILING_COMPONENT`).
  Switching calls `FlatLaf.updateUI()`, which restyles every open window. "Match Windows" reads
  `HKCU\...\Themes\Personalize\AppsUseLightTheme` and re-checks it every 3 s.
- `FancyButton.updateUI()` re-applies its fill, or a theme switch would turn it back into a plain button.

## 2D effects (added 20 Dec 2026), and the CPU rules they must keep

- Effects: button hover/press, level meter, pulsing dot, tab/preview fade, eased progress bar on the
  video tab, and the "Done" status flashing green then fading back to grey.
- Measured cost: idle window ~0 CPU (the timer stops). While recording, the drawing thread uses
  ~250 ms per 5 s (~5% of one core). A first version cost about 3x that. The causes, so they don't come back:
  1. **No permanent `JLayer` around a tab.** `JLayer` is a painting origin: every child repaint was redrawn
     from the tab pane down. Fades use a temporary glass-pane snapshot instead.
  2. **No per-frame `LinearGradientPaint` / antialiased shapes for things that animate constantly.**
     Pre-render into images at screen resolution (`getTransform().getScaleX()`) and copy them.
  3. **Small dirty regions.** Swing merges all dirty rectangles per frame, and at 125% scaling it copies the
     merged area through a scaled buffer. One whole-list `repaint()` at 10 Hz made every frame big;
     only the growing file's row is repainted now, once a second.
- The meter and the dot repaint at most ~30 fps. Short tweens (fade, hover) run at 60.
- To measure: diff `jstack <pid>` per-thread `cpu=` 5 s apart while recording a looping tone. The
  C2 compiler thread stays busy for a minute or more after Start; that's JIT warm-up, not the effects.
- MP3 recording costs far more than the window: the no-window `--record` mode alone used about one core
  in the first seconds (jump3r encoding plus warm-up). WAV recording without the window uses almost none.
- FlatLaf's font is larger than the Windows one: the window is now ~870×890 at 125% scaling.

## Possible next steps (not built)

Choosing a non-default device,
a scheduled start time.
