package com.systemrecorder.ui;

import com.systemrecorder.video.FfmpegTools;
import com.systemrecorder.video.MergeSpec;
import com.systemrecorder.video.PreviewCommands;
import com.systemrecorder.video.TimeText;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.io.InputStream;

/**
 * Plays the would-be result of "Add audio to video" before it is saved: the trimmed
 * picture with the new sound (song, original mix, volumes, fade), all from ffmpeg pipes.
 *
 * <p>Two ffmpeg processes run side by side: one sends frames, one sends sound into a
 * Java Sound line. Frames are shown against a wall clock started when the first sound
 * is played, so picture and sound stay together. Pause and seek simply restart both
 * processes at the new position (ffmpeg starts in well under a second).
 */
final class PreviewPlayer extends JDialog {

    private static final int FRAME_BYTES = PreviewCommands.WIDTH * PreviewCommands.HEIGHT * 3;

    private final FfmpegTools tools;
    private MergeSpec spec;
    private double duration;

    private final Canvas canvas = new Canvas();
    private final JButton playButton = new com.systemrecorder.ui.fx.FancyButton("▶ Play");
    private final JSlider seek = new JSlider(0, 1000, 0);
    private final JLabel timeLabel = new JLabel("0:00 / 0:00");
    private final JLabel note = new JLabel(" ");
    private final Timer uiTimer;

    // preview listening volume only; the saved file is not affected
    private static final java.util.prefs.Preferences PREFS = java.util.prefs.Preferences.userNodeForPackage(PreviewPlayer.class);
    private final JSlider volume = new JSlider(0, 100, PREFS.getInt("previewVolume", 80));
    private final JButton muteButton = new JButton();
    private final JLabel volumeLabel = new JLabel();
    private volatile boolean muted;
    private volatile float gain = 1f;

    // playback state; touched by the EDT and the two worker threads
    private volatile int generation;
    private volatile boolean playing;
    private volatile double startPos;        // where the current run began, in seconds
    private volatile long clockStartNanos;   // 0 = clock not started yet
    private volatile Process videoProc;
    private volatile Process audioProc;
    private volatile SourceDataLine line;
    private double pausedAt;

    PreviewPlayer(Window owner, FfmpegTools tools) {
        super(owner, "Preview (not saved yet)", ModalityType.MODELESS);
        this.tools = tools;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                stopRun();
                uiTimer.stop();
            }
        });
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> togglePlay(),
                KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(new EmptyBorder(8, 8, 8, 8));
        canvas.setPreferredSize(new Dimension(PreviewCommands.WIDTH, PreviewCommands.HEIGHT));
        root.add(canvas, BorderLayout.CENTER);

        JPanel controls = new JPanel(new BorderLayout(8, 4));
        playButton.setPreferredSize(new Dimension(100, 30));
        controls.add(playButton, BorderLayout.WEST);
        controls.add(seek, BorderLayout.CENTER);
        timeLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        volume.setPreferredSize(new Dimension(110, volume.getPreferredSize().height));
        volume.setToolTipText("Preview volume (doesn't change the saved video). Up/Down arrows, M = mute");
        volume.setFocusable(false); // keep arrow keys for volume, Space for play
        muteButton.setFocusable(false);
        muteButton.setMargin(new Insets(2, 6, 2, 6));
        muteButton.setToolTipText("Mute / unmute the preview (M)");
        volumeLabel.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        volumeLabel.setPreferredSize(new Dimension(40, 16));
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.add(timeLabel);
        right.add(Box.createHorizontalStrut(8));
        right.add(muteButton);
        right.add(volume);
        right.add(volumeLabel);
        controls.add(right, BorderLayout.EAST);
        Theme.muted(note);
        Theme.filled(playButton, Theme.ACCENT, 0);
        controls.add(note, BorderLayout.SOUTH);
        root.add(controls, BorderLayout.SOUTH);
        setContentPane(root);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                com.systemrecorder.ui.fx.FadeLayer.fadeIn(root); // gentle fade-in when the preview opens
            }
        });

        playButton.addActionListener(e -> togglePlay());
        playButton.setFocusable(false);
        seek.setFocusable(false); // arrow keys belong to the window: Up/Down volume, Left/Right ±5 s
        getRootPane().registerKeyboardAction(e -> seekTo(currentPos() - 5),
                KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> seekTo(currentPos() + 5),
                KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        volume.addChangeListener(e -> {
            if (volume.getValue() > 0) muted = false;
            updateVolume();
            if (!volume.getValueIsAdjusting()) PREFS.putInt("previewVolume", volume.getValue());
        });
        muteButton.addActionListener(e -> toggleMute());
        getRootPane().registerKeyboardAction(e -> volume.setValue(Math.min(100, volume.getValue() + 10)),
                KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> volume.setValue(Math.max(0, volume.getValue() - 10)),
                KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> toggleMute(),
                KeyStroke.getKeyStroke(KeyEvent.VK_M, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        updateVolume();
        seek.addChangeListener(e -> {
            if (seek.getValueIsAdjusting()) {
                timeLabel.setText(TimeText.format(sliderSeconds()) + " / " + TimeText.format(duration));
            } else if (seek.getClientProperty("programmatic") == null) {
                seekTo(sliderSeconds());
            }
        });
        uiTimer = new Timer(200, e -> refreshTime());
        uiTimer.start();
        pack();
        setLocationRelativeTo(owner);
    }

    /** Loads new settings (each press of Preview) and shows the first frame. */
    void load(MergeSpec newSpec) {
        if (getContentPane() instanceof JComponent c) com.systemrecorder.ui.fx.FadeLayer.fadeIn(c); // refresh: fade again
        stopRun();
        spec = newSpec;
        duration = newSpec.outputDuration();
        pausedAt = 0;
        note.setText("<html>Length " + TimeText.format(duration) + ". After changing settings, press Preview again.<br>"
                + "Keys: Space play/pause · Left/Right 5 s · Up/Down volume · M mute</html>");
        setSlider(0);
        showFrameAt(0);
        refreshTime();
    }

    private double currentPos() {
        return playing ? position() : pausedAt;
    }

    private void toggleMute() {
        muted = !muted;
        updateVolume();
    }

    /** Slider 0..100 → gain on a squared curve, which feels even to the ear. */
    private void updateVolume() {
        float v = volume.getValue() / 100f;
        gain = muted ? 0f : v * v;
        boolean silent = muted || volume.getValue() == 0;
        muteButton.setText(silent ? "Unmute" : "Mute");
        volumeLabel.setText(muted ? "muted" : volume.getValue() + "%");
    }

    /** Scales 16-bit little-endian samples in place by the current preview volume. */
    private void applyGain(byte[] buf, int len) {
        float g = gain;
        if (g >= 0.999f) return;
        for (int i = 0; i + 1 < len; i += 2) {
            int sample = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
            int scaled = Math.round(sample * g);
            buf[i] = (byte) scaled;
            buf[i + 1] = (byte) (scaled >> 8);
        }
    }

    /** Stops playback and its ffmpeg processes immediately. */
    void shutdown() {
        stopRun();
        uiTimer.stop();
    }

    // --- controls --------------------------------------------------------------

    private void togglePlay() {
        if (playing) {
            pausedAt = position();
            stopRun();
            showFrameAt(pausedAt); // keep the paused picture
        } else {
            if (pausedAt >= duration - 0.05) pausedAt = 0; // at the end: play again from the start
            startRun(pausedAt);
        }
        playButton.setText(playing ? "❚❚ Pause" : "▶ Play");
    }

    private void seekTo(double sec) {
        pausedAt = Math.max(0, Math.min(sec, duration));
        if (playing) {
            startRun(pausedAt);
        } else {
            showFrameAt(pausedAt);
        }
    }

    private double sliderSeconds() {
        return seek.getValue() / 1000.0 * duration;
    }

    private void setSlider(double sec) {
        seek.putClientProperty("programmatic", Boolean.TRUE);
        seek.setValue(duration <= 0 ? 0 : (int) Math.round(sec / duration * 1000));
        seek.putClientProperty("programmatic", null);
    }

    private void refreshTime() {
        if (seek.getValueIsAdjusting()) return;
        double pos = playing ? position() : pausedAt;
        timeLabel.setText(TimeText.format(Math.min(pos, duration)) + " / " + TimeText.format(duration));
        setSlider(pos);
    }

    /** Current playback position in seconds. */
    private double position() {
        long start = clockStartNanos;
        if (!playing || start == 0) return startPos;
        return startPos + (System.nanoTime() - start) / 1e9;
    }

    // --- playback --------------------------------------------------------------

    private void startRun(double from) {
        stopRun();
        int gen = ++generation;
        startPos = from;
        clockStartNanos = 0;
        playing = true;
        MergeSpec s = spec.startingAt(from);
        long launched = System.nanoTime();
        try {
            videoProc = start(PreviewCommands.video(tools, s, false));
            audioProc = start(PreviewCommands.audio(tools, s));
        } catch (IOException e) {
            playing = false;
            note.setText("Could not start the preview: " + e.getMessage());
            return;
        }
        Process vp = videoProc, ap = audioProc;
        Thread audio = new Thread(() -> playAudio(gen, ap), "preview-audio");
        Thread video = new Thread(() -> playVideo(gen, vp, launched), "preview-video");
        audio.setDaemon(true);
        video.setDaemon(true);
        audio.start();
        video.start();
    }

    private void stopRun() {
        generation++;
        playing = false;
        Process vp = videoProc, ap = audioProc;
        if (vp != null) vp.destroyForcibly();
        if (ap != null) ap.destroyForcibly();
        videoProc = audioProc = null;
        SourceDataLine l = line;
        if (l != null) {
            l.stop();
            l.flush();
            l.close();
            line = null;
        }
    }

    private static Process start(java.util.List<String> cmd) throws IOException {
        return new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    private void playAudio(int gen, Process p) {
        AudioFormat fmt = new AudioFormat(PreviewCommands.SAMPLE_RATE, 16, 2, true, false);
        SourceDataLine l;
        try {
            l = AudioSystem.getSourceDataLine(fmt);
            l.open(fmt, PreviewCommands.SAMPLE_RATE); // ~0.25 s buffer
        } catch (LineUnavailableException | IllegalArgumentException e) {
            SwingUtilities.invokeLater(() -> note.setText("No sound device for the preview: " + e.getMessage()));
            return; // the video thread starts the clock on its own
        }
        if (gen != generation) {
            l.close();
            return;
        }
        line = l;
        l.start();
        byte[] buf = new byte[4800]; // 25 ms
        try (InputStream in = p.getInputStream()) {
            int n;
            while (gen == generation && (n = in.readNBytes(buf, 0, buf.length)) > 0) {
                if (clockStartNanos == 0) clockStartNanos = System.nanoTime();
                applyGain(buf, n);
                l.write(buf, 0, n - (n % 4));
            }
            if (gen == generation) l.drain();
        } catch (IOException | IllegalStateException ignored) {
            // stopped
        }
    }

    private void playVideo(int gen, Process p, long launched) {
        int frame = 0;
        try (InputStream in = p.getInputStream()) {
            while (gen == generation) {
                BufferedImage img = new BufferedImage(PreviewCommands.WIDTH, PreviewCommands.HEIGHT, BufferedImage.TYPE_3BYTE_BGR);
                byte[] data = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
                if (in.readNBytes(data, 0, FRAME_BYTES) < FRAME_BYTES) break; // end of video
                if (frame == 0) {
                    canvas.show(img); // first picture at once, then wait for sound to start the clock
                    while (gen == generation && clockStartNanos == 0
                            && System.nanoTime() - launched < 1_500_000_000L) {
                        sleep(5);
                    }
                    if (clockStartNanos == 0) clockStartNanos = System.nanoTime();
                }
                double due = startPos + (double) frame / PreviewCommands.FPS;
                double wait = due - position();
                if (wait > 0) {
                    sleep((long) (wait * 1000));
                } else if (wait < -0.1 && frame > 0) {
                    frame++;
                    continue; // running late: skip drawing this one
                }
                if (gen != generation) break;
                canvas.show(img);
                frame++;
            }
        } catch (IOException ignored) {
            // stopped
        }
        if (gen != generation) return;
        // picture finished: let the clock reach the end, then stop
        while (gen == generation && position() < startPos + Math.max(0, duration - startPos)) {
            sleep(20);
        }
        if (gen == generation) {
            SwingUtilities.invokeLater(() -> {
                if (gen != generation) return;
                pausedAt = duration;
                stopRun();
                playButton.setText("▶ Play");
                refreshTime();
            });
        }
    }

    /** Shows the single frame at {@code sec} (for paused seeking and the first look). */
    private void showFrameAt(double sec) {
        int gen = generation;
        MergeSpec s = spec.startingAt(Math.min(sec, Math.max(0, duration - 0.05)));
        Thread t = new Thread(() -> {
            try {
                Process p = start(PreviewCommands.video(tools, s, true));
                BufferedImage img = new BufferedImage(PreviewCommands.WIDTH, PreviewCommands.HEIGHT, BufferedImage.TYPE_3BYTE_BGR);
                byte[] data = ((DataBufferByte) img.getRaster().getDataBuffer()).getData();
                try (InputStream in = p.getInputStream()) {
                    if (in.readNBytes(data, 0, FRAME_BYTES) == FRAME_BYTES && gen == generation && !playing) {
                        canvas.show(img);
                    }
                }
                p.destroyForcibly();
            } catch (IOException ignored) {
                // nothing to show
            }
        }, "preview-frame");
        t.setDaemon(true);
        t.start();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(Math.max(1, ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Draws the latest frame, scaled to fit with its shape kept. */
    private static final class Canvas extends JComponent {
        private volatile BufferedImage image;

        void show(BufferedImage img) {
            image = img;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, getWidth(), getHeight());
            BufferedImage img = image;
            if (img == null) return;
            double scale = Math.min((double) getWidth() / img.getWidth(), (double) getHeight() / img.getHeight());
            int w = (int) (img.getWidth() * scale), h = (int) (img.getHeight() * scale);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(img, (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
        }
    }
}
