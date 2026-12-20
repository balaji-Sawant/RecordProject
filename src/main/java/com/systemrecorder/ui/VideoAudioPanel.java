package com.systemrecorder.ui;

import com.systemrecorder.video.FfmpegTools;
import com.systemrecorder.video.MediaInfo;
import com.systemrecorder.video.MergeRunner;
import com.systemrecorder.video.MergeSpec;
import com.systemrecorder.video.TimeText;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;
import java.util.prefs.Preferences;

/**
 * The "Add audio to video" tab: pick a video and a song (e.g. one just recorded), trim
 * either, choose whether the video's own sound is removed or mixed under, and save a new MP4.
 */
final class VideoAudioPanel extends JPanel {

    private static final Preferences PREFS = Preferences.userNodeForPackage(VideoAudioPanel.class);
    private static final String[] VIDEO_EXT = {"mp4", "mkv", "mov", "avi", "webm", "m4v", "wmv", "flv", "3gp"};
    private static final String[] AUDIO_EXT = {"mp3", "wav", "m4a", "aac", "flac", "ogg", "opus", "wma"};

    private final Supplier<Path> recordingsFolder;

    private final JTextField videoField = new JTextField(30);
    private final JButton videoBrowse = new JButton("Browse…");
    private final JButton videoPlay = new JButton("Play");
    private final JLabel videoInfoLabel = new JLabel(" ");
    private final JTextField videoStart = new JTextField(7);
    private final JTextField videoEnd = new JTextField(7);

    private final JTextField songField = new JTextField(30);
    private final JButton songBrowse = new JButton("Browse…");
    private final JButton songPlay = new JButton("Play");
    private final JLabel songInfoLabel = new JLabel(" ");
    private final JTextField songStart = new JTextField(7);
    private final JTextField songEnd = new JTextField(7);
    private final JTextField songAt = new JTextField("0:00", 7);

    private final JRadioButton replaceRadio = new JRadioButton("Remove the video's original audio (only the song is heard)", true);
    private final JRadioButton mixRadio = new JRadioButton("Keep the original audio and mix the song over it");
    private final JSlider originalVolume = volumeSlider(60);
    private final JSlider songVolume = volumeSlider(100);
    private final JSlider finalVolume = volumeSlider(100);
    private final JLabel originalVolumeLabel = new JLabel("Original volume:");
    private final JCheckBox fadeOut = new JCheckBox("Fade the sound out over the last 2 seconds", true);

    private final JTextField outputField = new JTextField(30);
    private final JButton outputBrowse = new JButton("Browse…");

    private final JButton previewButton = new com.systemrecorder.ui.fx.FancyButton("▶ Preview");
    private final JButton createButton = new com.systemrecorder.ui.fx.FancyButton("Create video");
    private double progressShown, progressTarget;
    private boolean progressAnimating;
    private PreviewPlayer preview;
    private final JButton cancelButton = new JButton("Cancel");
    private final JButton playResult = new JButton("Play result");
    private final JButton openResultFolder = new JButton("Open folder");
    private final JProgressBar progress = new JProgressBar(0, 1000);
    private final JLabel status = new JLabel("Preparing ffmpeg…");

    private FfmpegTools tools;
    private MediaInfo videoInfo;
    private MediaInfo songInfo;
    private MergeRunner runner;
    private Path lastResult;
    private boolean outputNamedByUser;

    VideoAudioPanel(Supplier<Path> recordingsFolder) {
        super(new BorderLayout(0, 10));
        this.recordingsFolder = recordingsFolder;
        setBorder(new EmptyBorder(10, 10, 10, 10));
        add(buildForm(), BorderLayout.CENTER);
        add(buildBottom(), BorderLayout.SOUTH);
        wire();
        updateEnabled();
        loadTools();
    }

    // --- layout ----------------------------------------------------------------

    private JPanel buildForm() {
        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));

        JPanel video = section("1. Video");
        addRow(video, 0, new JLabel("Video file:"), grow(videoField), videoBrowse, videoPlay);
        addRow(video, 1, new JLabel(""), videoInfoLabel);
        addRow(video, 2, new JLabel("Trim video:"), row(new JLabel("start "), videoStart,
                new JLabel("   end "), videoEnd, hint("   blank = whole video; e.g. 0:15 or 1:02:30")));
        form.add(video);

        JPanel song = section("2. Song / audio");
        addRow(song, 0, new JLabel("Audio file:"), grow(songField), songBrowse, songPlay);
        addRow(song, 1, new JLabel(""), songInfoLabel);
        addRow(song, 2, new JLabel("Trim audio:"), row(new JLabel("start "), songStart,
                new JLabel("   end "), songEnd, hint("   blank = whole song")));
        addRow(song, 3, new JLabel("Song starts at:"), row(songAt, hint("   time in the (trimmed) video where the song begins")));
        form.add(song);

        JPanel sound = section("3. Sound");
        ButtonGroup g = new ButtonGroup();
        g.add(replaceRadio);
        g.add(mixRadio);
        addRow(sound, 0, new JLabel(""), replaceRadio);
        addRow(sound, 1, new JLabel(""), mixRadio);
        addRow(sound, 2, originalVolumeLabel, row(originalVolume, hint("  (only when mixing)")));
        addRow(sound, 3, new JLabel("Song volume:"), songVolume);
        addRow(sound, 4, new JLabel("Final volume:"), row(finalVolume,
                hint("  whole soundtrack; over 100% won't distort")));
        addRow(sound, 5, new JLabel(""), fadeOut);
        form.add(sound);

        JPanel out = section("4. Save as");
        addRow(out, 0, new JLabel("New video:"), grow(outputField), outputBrowse);
        form.add(out);
        return form;
    }

    private JPanel buildBottom() {
        JPanel bottom = new JPanel(new BorderLayout(0, 6));
        Theme.filled(createButton, Theme.ACCENT, 2);
        createButton.setPreferredSize(new Dimension(200, 38));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        Theme.filled(previewButton, Theme.SUCCESS, 2);
        previewButton.setPreferredSize(new Dimension(140, 38));
        previewButton.setToolTipText("Watch and hear the result with the current settings, without saving");
        buttons.add(previewButton);
        buttons.add(createButton);
        buttons.add(cancelButton);
        buttons.add(Box.createHorizontalStrut(20));
        buttons.add(playResult);
        buttons.add(openResultFolder);
        bottom.add(buttons, BorderLayout.NORTH);
        progress.setPreferredSize(new Dimension(300, 14));
        bottom.add(progress, BorderLayout.CENTER);
        Theme.muted(status);
        Theme.barColor(progress, Theme.ACCENT);
        bottom.add(status, BorderLayout.SOUTH);
        return bottom;
    }

    private static JPanel section(String title) {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createTitledBorder(title), new EmptyBorder(2, 6, 4, 6)));
        p.setAlignmentX(LEFT_ALIGNMENT);
        return p;
    }

    /** Puts {@code parts} on one grid row; a part wrapped by {@link #grow} takes spare width. */
    private static void addRow(JPanel p, int y, JComponent... parts) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y;
        c.insets = new Insets(2, 3, 2, 3);
        c.anchor = GridBagConstraints.WEST;
        boolean anyGrows = false;
        for (JComponent part : parts) anyGrows |= Boolean.TRUE.equals(part.getClientProperty("grow"));
        for (int i = 0; i < parts.length; i++) {
            c.gridx = i;
            boolean last = i == parts.length - 1;
            boolean grows = Boolean.TRUE.equals(parts[i].getClientProperty("grow"));
            // a row with nothing stretchy gives its last cell the spare width, so the
            // grid stays left-aligned instead of floating to the middle
            c.weightx = grows || (last && !anyGrows) ? 1 : 0;
            c.fill = grows ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
            c.gridwidth = last && i < 3 && !grows ? 4 - i : 1;
            p.add(parts[i], c);
        }
    }

    private static JComponent grow(JComponent c) {
        c.putClientProperty("grow", Boolean.TRUE);
        return c;
    }

    private static JPanel row(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        for (JComponent part : parts) p.add(part);
        return p;
    }

    private static JLabel hint(String text) {
        JLabel l = new JLabel(text);
        Theme.muted(l);
        return l;
    }

    private static JSlider volumeSlider(int value) {
        JSlider s = new JSlider(0, 200, value);
        s.setMajorTickSpacing(50);
        s.setPaintTicks(true);
        s.setPreferredSize(new Dimension(220, 40));
        java.util.Hashtable<Integer, JLabel> labels = new java.util.Hashtable<>();
        labels.put(0, new JLabel("0%"));
        labels.put(100, new JLabel("100%"));
        labels.put(200, new JLabel("200%"));
        s.setLabelTable(labels);
        s.setPaintLabels(true);
        return s;
    }

    // --- behaviour -------------------------------------------------------------

    private void wire() {
        videoBrowse.addActionListener(e -> {
            File f = choose("Choose the video", videoField.getText(), "Videos", VIDEO_EXT, false);
            if (f != null) setVideo(f.toPath());
        });
        songBrowse.addActionListener(e -> {
            String start = songField.getText().isBlank() ? recordingsFolder.get().toString() : songField.getText();
            File f = choose("Choose the song", start, "Audio", AUDIO_EXT, false);
            if (f != null) setSong(f.toPath());
        });
        outputBrowse.addActionListener(e -> {
            File f = choose("Save the new video as", outputField.getText(), "MP4 video", new String[]{"mp4"}, true);
            if (f != null) {
                String name = f.getName().toLowerCase();
                if (!name.contains(".")) f = new File(f.getPath() + ".mp4");
                outputField.setText(f.getPath());
                outputNamedByUser = true;
            }
        });
        videoPlay.addActionListener(e -> openFile(videoField.getText()));
        songPlay.addActionListener(e -> openFile(songField.getText()));
        playResult.addActionListener(e -> { if (lastResult != null) openFile(lastResult.toString()); });
        openResultFolder.addActionListener(e -> { if (lastResult != null) openFile(lastResult.getParent().toString()); });
        // a path typed or pasted in is read when Enter is pressed or the field is left
        onPathTyped(videoField, () -> setVideo(Path.of(videoField.getText().trim())), () -> videoInfo);
        onPathTyped(songField, () -> setSong(Path.of(songField.getText().trim())), () -> songInfo);
        replaceRadio.addActionListener(e -> updateEnabled());
        mixRadio.addActionListener(e -> updateEnabled());
        createButton.addActionListener(e -> create());
        previewButton.addActionListener(e -> openPreview());
        cancelButton.addActionListener(e -> {
            if (runner != null) {
                status.setText("Cancelling…");
                runner.cancel();
            }
        });
    }

    private void onPathTyped(JTextField field, Runnable load, Supplier<MediaInfo> info) {
        Runnable check = () -> {
            String t = field.getText().trim();
            if (t.isEmpty() || t.equals(field.getClientProperty("probed"))) return;
            if (!new File(t).isFile()) return;
            load.run();
        };
        field.addActionListener(e -> check.run());
        field.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                check.run();
            }
        });
    }

    private File choose(String title, String current, String what, String[] ext, boolean save) {
        File start = current == null || current.isBlank() ? new File(PREFS.get("lastDir", System.getProperty("user.home")))
                : new File(current.trim());
        JFileChooser ch = new JFileChooser(start.isDirectory() ? start : start.getParentFile());
        if (!start.isDirectory()) ch.setSelectedFile(start);
        ch.setDialogTitle(title);
        ch.setFileFilter(new FileNameExtensionFilter(what + " (" + String.join(", ", ext) + ")", ext));
        int r = save ? ch.showSaveDialog(this) : ch.showOpenDialog(this);
        if (r != JFileChooser.APPROVE_OPTION) return null;
        File f = ch.getSelectedFile();
        if (f.getParentFile() != null) PREFS.put("lastDir", f.getParent());
        return f;
    }

    /** Fills in the video and reads its length. */
    void setVideo(Path file) {
        videoField.setText(file.toString());
        videoInfo = null;
        videoStart.setText("");
        videoEnd.setText("");
        if (!outputNamedByUser) {
            String name = file.getFileName().toString().replaceFirst("\\.[^.]+$", "");
            outputField.setText(file.resolveSibling(name + "_with_song.mp4").toString());
        }
        probe(file, videoInfoLabel, true);
    }

    /** Fills in the song (also used by the Record tab's "Use in video" button). */
    void setSong(Path file) {
        songField.setText(file.toString());
        songInfo = null;
        songStart.setText("");
        songEnd.setText("");
        probe(file, songInfoLabel, false);
    }

    private void probe(Path file, JLabel label, boolean isVideo) {
        (isVideo ? videoField : songField).putClientProperty("probed", file.toString());
        Theme.muted(label);
        label.setText("Reading…");
        updateEnabled();
        new SwingWorker<MediaInfo, Void>() {
            @Override
            protected MediaInfo doInBackground() throws Exception {
                return FfmpegTools.get().probe(file);
            }

            @Override
            protected void done() {
                String current = (isVideo ? videoField : songField).getText();
                if (!current.equals(file.toString())) return; // user picked another file meanwhile
                try {
                    MediaInfo info = get();
                    if (isVideo && !info.hasVideo()) throw new IOException("This file has no video picture.");
                    if (!isVideo && !info.hasAudio()) throw new IOException("This file has no sound.");
                    if (isVideo) videoInfo = info; else songInfo = info;
                    label.setText("Length " + TimeText.format(info.duration())
                            + (isVideo ? (info.hasAudio() ? ", has its own sound" : ", silent (no sound of its own)") : ""));
                } catch (Exception ex) {
                    Throwable t = ex.getCause() != null ? ex.getCause() : ex;
                    Theme.danger(label);
                    label.setText(t.getMessage());
                }
                updateEnabled();
            }
        }.execute();
    }

    private void loadTools() {
        new SwingWorker<FfmpegTools, Void>() {
            @Override
            protected FfmpegTools doInBackground() throws Exception {
                return FfmpegTools.get();
            }

            @Override
            protected void done() {
                try {
                    tools = get();
                    status.setText("Ready (" + tools.source() + "). Choose a video and a song.");
                } catch (Exception ex) {
                    Throwable t = ex.getCause() != null ? ex.getCause() : ex;
                    status.setText("ffmpeg could not be started: " + t.getMessage());
                }
                updateEnabled();
            }
        }.execute();
    }

    /** Builds the spec from the form; throws IllegalArgumentException with a message for the user. */
    private MergeSpec buildSpec(boolean forSave) {
        if (forSave && outputField.getText().isBlank()) throw new IllegalArgumentException("Choose where to save the new video.");
        // preview never writes a file; a placeholder keeps validation simple
        Path out = outputField.getText().isBlank() ? Path.of("preview.mp4") : Path.of(outputField.getText().trim());
        MergeSpec spec = new MergeSpec(
                Path.of(videoField.getText().trim()), videoInfo,
                TimeText.parse(videoStart.getText()), TimeText.parse(videoEnd.getText()),
                Path.of(songField.getText().trim()), songInfo,
                TimeText.parse(songStart.getText()), TimeText.parse(songEnd.getText()),
                orZero(TimeText.parse(songAt.getText())),
                replaceRadio.isSelected(), originalVolume.getValue() / 100.0, songVolume.getValue() / 100.0,
                fadeOut.isSelected(), out, finalVolume.getValue() / 100.0, 0);
        String problem = spec.problem();
        if (problem != null && (forSave || !problem.startsWith("Save the result"))) {
            throw new IllegalArgumentException(problem);
        }
        return spec;
    }

    private void openPreview() {
        MergeSpec spec;
        try {
            spec = buildSpec(false);
        } catch (IllegalArgumentException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Preview", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (preview == null || !preview.isDisplayable()) {
            preview = new PreviewPlayer(SwingUtilities.getWindowAncestor(this), tools);
        }
        preview.load(spec);
        preview.setVisible(true);
        preview.toFront();
    }

    void closePreview() {
        if (preview != null) {
            preview.shutdown(); // kill its ffmpeg processes now, before the app exits
            preview.dispose();
        }
    }

    private void create() {
        MergeSpec spec;
        try {
            spec = buildSpec(true);
            Path out = spec.output();
            if (out.getParent() != null) Files.createDirectories(out.getParent());
        } catch (IllegalArgumentException | IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Add audio to video", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (Files.exists(spec.output())) {
            int r = JOptionPane.showConfirmDialog(this, spec.output().getFileName() + " already exists. Replace it?",
                    "Add audio to video", JOptionPane.YES_NO_OPTION);
            if (r != JOptionPane.YES_OPTION) return;
        }

        runner = new MergeRunner(tools);
        MergeRunner mine = runner;
        lastResult = null;
        easeProgress(0, true);
        status.setText("Creating " + spec.output().getFileName() + " (" + TimeText.format(spec.outputDuration()) + " long)…");
        updateEnabled();
        new SwingWorker<Void, Double>() {
            @Override
            protected Void doInBackground() throws Exception {
                mine.run(spec, this::publish);
                return null;
            }

            @Override
            protected void process(java.util.List<Double> chunks) {
                double v = chunks.get(chunks.size() - 1);
                easeProgress(v, false);
            }

            @Override
            protected void done() {
                runner = null;
                try {
                    get();
                    lastResult = spec.output();
                    easeProgress(1, false);
                    status.setText("Done: " + spec.output() + "  (" + size(spec.output()) + ")");
                    flashSuccess(status);
                } catch (Exception ex) {
                    Throwable t = ex.getCause() != null ? ex.getCause() : ex;
                    easeProgress(0, true);
                    if ("Cancelled".equals(t.getMessage())) {
                        status.setText("Cancelled. Nothing was saved.");
                    } else {
                        status.setText("Failed. See the message for details.");
                        JTextArea text = new JTextArea(t.getMessage(), 12, 60);
                        text.setEditable(false);
                        JOptionPane.showMessageDialog(VideoAudioPanel.this, new JScrollPane(text),
                                "Could not create the video", JOptionPane.ERROR_MESSAGE);
                    }
                }
                updateEnabled();
            }
        }.execute();
    }

    /** Eases the bar toward {@code v} (0..1) instead of jumping; {@code now} skips the easing. */
    private void easeProgress(double v, boolean now) {
        progressTarget = v;
        if (now) {
            progressShown = v;
            progress.setValue((int) Math.round(v * 1000));
            return;
        }
        if (progressAnimating) return;
        progressAnimating = true;
        com.systemrecorder.ui.fx.Animator.loop(() -> {
            progressShown = com.systemrecorder.ui.fx.Animator.approach(progressShown, progressTarget, 0.18);
            progress.setValue((int) Math.round(progressShown * 1000));
            boolean moving = progressShown != progressTarget;
            if (!moving) progressAnimating = false;
            return moving;
        });
    }

    /** Shows a label in green for a few seconds, then lets it fade back to the hint grey. */
    private static void flashSuccess(JComponent label) {
        Color from = Theme.SUCCESS;
        Theme.textColor(label, from);
        Timer hold = new Timer(2500, e -> {
            Color to = UIManager.getColor("App.mutedForeground");
            if (to == null) to = Color.GRAY;
            Color end = to;
            com.systemrecorder.ui.fx.Animator.tween(700, t -> Theme.textColor(label, mix(from, end, t)),
                    () -> Theme.muted(label));
        });
        hold.setRepeats(false);
        hold.start();
    }

    private static Color mix(Color a, Color b, double t) {
        return new Color((int) (a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }

    private void updateEnabled() {
        boolean busy = runner != null;
        boolean mixing = mixRadio.isSelected();
        for (JComponent c : new JComponent[]{videoField, videoBrowse, videoStart, videoEnd, songField, songBrowse,
                songStart, songEnd, songAt, replaceRadio, mixRadio, songVolume, finalVolume, fadeOut, outputField, outputBrowse}) {
            c.setEnabled(!busy);
        }
        originalVolume.setEnabled(!busy && mixing);
        originalVolumeLabel.setEnabled(!busy && mixing);
        videoPlay.setEnabled(!videoField.getText().isBlank());
        songPlay.setEnabled(!songField.getText().isBlank());
        createButton.setEnabled(!busy && tools != null && videoInfo != null && songInfo != null);
        previewButton.setEnabled(tools != null && videoInfo != null && songInfo != null);
        cancelButton.setEnabled(busy);
        playResult.setEnabled(!busy && lastResult != null);
        openResultFolder.setEnabled(!busy && lastResult != null);
    }

    /** True while ffmpeg is running, so the window can warn before quitting. */
    boolean isBusy() {
        return runner != null;
    }

    void cancelIfBusy() {
        if (runner != null) runner.cancel();
    }

    private static double orZero(Double d) {
        return d == null ? 0 : d;
    }

    private void openFile(String path) {
        try {
            Desktop.getDesktop().open(new File(path.trim()));
        } catch (IOException | RuntimeException ex) {
            JOptionPane.showMessageDialog(this, "Could not open " + path + ": " + ex.getMessage(),
                    "Add audio to video", JOptionPane.WARNING_MESSAGE);
        }
    }

    private static String size(Path p) {
        try {
            return MainWindow.human(Files.size(p));
        } catch (IOException e) {
            return "?";
        }
    }
}
