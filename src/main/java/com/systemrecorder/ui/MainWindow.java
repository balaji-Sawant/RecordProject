package com.systemrecorder.ui;

import com.systemrecorder.details.SongDetails;
import com.systemrecorder.record.OutputFormat;
import com.systemrecorder.record.RecordSettings;
import com.systemrecorder.record.Recorder;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.prefs.Preferences;

/** The recorder window: pick a folder, press Start, press Stop. */
public final class MainWindow extends JFrame {

    private static final Preferences PREFS = Preferences.userNodeForPackage(MainWindow.class);

    private final JTextField folderField = new JTextField(32);
    private final JTextField prefixField = new JTextField(16);
    private final JComboBox<OutputFormat> formatBox = new JComboBox<>(OutputFormat.values());
    private final JComboBox<String> bitrateBox = new JComboBox<>(new String[]{
            "128 kbps (~1 MB/min)", "192 kbps (~1.4 MB/min)", "256 kbps (~1.9 MB/min)", "320 kbps (~2.4 MB/min)"});
    private static final int[] BITRATES = {128, 192, 256, 320};
    private final JLabel bitrateLabel = new JLabel("   Quality: ");
    private final JLabel wavNote = new JLabel("   lossless, about 11 MB per minute");
    private final JCheckBox splitBox = new JCheckBox("Start a new file every");
    private final JSpinner splitMinutes = new JSpinner(new SpinnerNumberModel(60, 1, 24 * 60, 5));
    private final JCheckBox stopBox = new JCheckBox("Stop automatically after");
    private final JSpinner stopMinutes = new JSpinner(new SpinnerNumberModel(30, 1, 24 * 60, 5));
    private final JButton browseButton = new JButton("Browse…");
    private final JButton openFolderButton = new JButton("Open folder");
    private final JButton startStopButton = new com.systemrecorder.ui.fx.FancyButton("● Start recording");
    private final JButton pauseButton = new com.systemrecorder.ui.fx.FancyButton("Pause");
    private final JButton newButton = new com.systemrecorder.ui.fx.FancyButton("+ New recording");
    private final com.systemrecorder.ui.fx.PulseDot onAir = new com.systemrecorder.ui.fx.PulseDot();
    private long lastListRefreshSecond = -1;
    private String deviceStatus = " ";
    private final com.systemrecorder.ui.fx.LevelMeter levelMeter = new com.systemrecorder.ui.fx.LevelMeter();
    private final JLabel timeLabel = new JLabel("00:00:00");
    private final JLabel fileLabel = new JLabel(" ");
    private final JLabel statusLabel = new JLabel("Ready. Press Start, then play anything on this computer.");
    private final DefaultListModel<Path> savedFiles = new DefaultListModel<>();
    private final JList<Path> savedList = new JList<>(savedFiles);

    private Recorder recorder;
    private final JTabbedPane tabs = new JTabbedPane();
    private final VideoAudioPanel videoPanel =
            new VideoAudioPanel(() -> Paths.get(folderField.getText().trim().isEmpty() ? "." : folderField.getText().trim()));
    private final JButton useInVideoButton = new JButton("Use selected in \"Add audio to video\" →");
    private final JButton detailsButton = new JButton("Song details…");
    private final JCheckBox detailsBox = new JCheckBox("Save song details after recording (lyric times, for video work)");
    private final JComboBox<SongDetails.Language> languageBox = new JComboBox<>(SongDetails.Language.values());
    private final JLabel detailsLabel = new JLabel(" ");
    private final SongDetails songDetails = new SongDetails(new DetailsListener());
    private volatile boolean detailsAvailable;
    private TrayController tray;
    private boolean toldAboutTray;

    public MainWindow() {
        super("System Audio Recorder");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (tray != null) hideToTray();
                else exit();
            }
        });

        loadPrefs();
        JPanel recordTab = buildContent();
        // each tab fades in and slides up slightly when chosen
        tabs.addTab("Record", recordTab);
        tabs.addTab("Add audio to video", videoPanel);
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedComponent() instanceof JComponent c) com.systemrecorder.ui.fx.FadeLayer.fadeIn(c);
        });
        tabs.putClientProperty(com.formdev.flatlaf.FlatClientProperties.TABBED_PANE_TRAILING_COMPONENT, themePicker());
        setContentPane(tabs);
        wireActions();
        tray = TrayController.install(new TrayController.Actions() {
            public void showWindow() { MainWindow.this.showWindow(); }
            public void startOrStop() { if (recorder == null) startRecording(); else stopRecording(); }
            public void togglePause() { MainWindow.this.togglePause(); }
            public void newRecording() { MainWindow.this.newRecording(); }
            public void openFolder() { MainWindow.this.openFolder(); }
            public void exitApp() { exit(); }
        });
        updateEnabled();
        checkSongDetails();
        pack();
        setMinimumSize(getSize());
        setLocationRelativeTo(null);
    }

    /** "Theme: Light / Dark / Match Windows", shown at the right end of the tab bar. */
    private JComponent themePicker() {
        JComboBox<Theme.Mode> box = new JComboBox<>(Theme.Mode.values());
        box.setSelectedItem(Theme.mode());
        box.setFocusable(false);
        box.setToolTipText("Light, dark, or follow the Windows app mode setting");
        box.addActionListener(e -> Theme.setMode((Theme.Mode) box.getSelectedItem()));
        JPanel p = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        p.setOpaque(false);
        JLabel label = new JLabel("Theme:");
        Theme.muted(label);
        p.add(label);
        p.add(box);
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setOpaque(false);
        wrap.add(p, BorderLayout.EAST);
        return wrap;
    }

    // --- tray ------------------------------------------------------------------

    /** The window's ✕ hides it; the app keeps running (and recording) in the tray. */
    private void hideToTray() {
        savePrefs();
        setVisible(false);
        if (!toldAboutTray) {
            toldAboutTray = true;
            tray.notify((recorder != null ? "Still recording. " : "Still running here. ")
                    + "Click the icon to open, right-click to stop or exit.");
        }
    }

    private void showWindow() {
        setVisible(true);
        setExtendedState(getExtendedState() & ~ICONIFIED);
        toFront();
        requestFocus();
    }

    private void refreshTray() {
        onAir.setState(recorder == null ? com.systemrecorder.ui.fx.PulseDot.State.IDLE
                : recorder.isPaused() ? com.systemrecorder.ui.fx.PulseDot.State.PAUSED
                : com.systemrecorder.ui.fx.PulseDot.State.RECORDING);
        if (tray == null) return;
        TrayController.State st = recorder == null ? TrayController.State.IDLE
                : recorder.isPaused() ? TrayController.State.PAUSED : TrayController.State.RECORDING;
        tray.setState(st, recorder == null ? null : timeLabel.getText());
    }

    // --- layout ----------------------------------------------------------------

    private JPanel buildContent() {
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBorder(new EmptyBorder(14, 14, 14, 14));

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0; c.gridy = 0;
        form.add(new JLabel("Save to folder:"), c);
        c.gridx = 1; c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        form.add(folderField, c);
        c.gridx = 2; c.fill = GridBagConstraints.NONE; c.weightx = 0;
        form.add(browseButton, c);
        c.gridx = 3;
        form.add(openFolderButton, c);

        c.gridx = 0; c.gridy = 1;
        form.add(new JLabel("File name starts with:"), c);
        c.gridx = 1; c.gridwidth = 3;
        JPanel prefixRow = row(prefixField, new JLabel("  + date and time, e.g. Recording_2026-12-20_10-30-00"));
        form.add(prefixRow, c);

        c.gridx = 0; c.gridy = 2; c.gridwidth = 1;
        form.add(new JLabel("Save as:"), c);
        c.gridx = 1; c.gridwidth = 3;
        bitrateBox.setPrototypeDisplayValue("320 kbps (~2.4 MB/min)    ");
        Dimension fd = formatBox.getPreferredSize();
        formatBox.setPreferredSize(new Dimension(fd.width + 30, fd.height)); // Windows look trims it to "W..."
        form.add(row(formatBox, wavNote, bitrateLabel, bitrateBox), c);

        c.gridx = 1; c.gridy = 3;
        form.add(row(splitBox, splitMinutes, new JLabel(" minutes")), c);
        c.gridy = 4;
        form.add(row(stopBox, stopMinutes, new JLabel(" minutes")), c);
        c.gridy = 5;
        detailsBox.setToolTipText("<html>Writes song.details.json next to each recording (up to 15 minutes long):<br>"
                + "lyric lines with times, heard words, silences, tempo. Runs in the background.</html>");
        languageBox.setToolTipText("Language of the singing");
        form.add(row(detailsBox, new JLabel("   Language: "), languageBox), c);
        c.gridwidth = 1;

        // form + buttons + meter keep their natural height; the saved list takes any spare
        // height (the window is as tall as the taller video tab)
        JPanel top = new JPanel(new BorderLayout(0, 12));
        top.add(form, BorderLayout.NORTH);

        JPanel middle = new JPanel(new BorderLayout(0, 8));
        startStopButton.setPreferredSize(new Dimension(260, 44));
        JPanel buttonRow = new JPanel(new FlowLayout(FlowLayout.CENTER));
        Dimension small = new Dimension(150, 44);
        pauseButton.setPreferredSize(small);
        newButton.setPreferredSize(small);
        pauseButton.setToolTipText("Pause and resume the same file");
        newButton.setToolTipText("Save this file and carry on recording into a new one");
        buttonRow.add(startStopButton);
        buttonRow.add(pauseButton);
        buttonRow.add(newButton);
        middle.add(buttonRow, BorderLayout.NORTH);

        JPanel meterPanel = new JPanel(new BorderLayout(10, 4));
        levelMeter.setPreferredSize(new Dimension(300, 16));
        timeLabel.setFont(new Font(Font.MONOSPACED, Font.BOLD, 22));
        meterPanel.add(new JLabel("Level"), BorderLayout.WEST);
        meterPanel.add(levelMeter, BorderLayout.CENTER);
        JPanel timeBox = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        timeBox.setOpaque(false);
        timeBox.add(onAir);
        timeBox.add(timeLabel);
        meterPanel.add(timeBox, BorderLayout.EAST);
        meterPanel.add(fileLabel, BorderLayout.SOUTH);
        middle.add(meterPanel, BorderLayout.CENTER);
        top.add(middle, BorderLayout.CENTER);
        root.add(top, BorderLayout.NORTH);

        JPanel bottom = new JPanel(new BorderLayout(0, 6));
        JList<Path> list = savedList;
        list.setVisibleRowCount(5);
        list.setFont(SongDetailsDialog.devanagariFont(list.getFont())); // Marathi/Hindi file names
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
                Path p = (Path) v;
                return super.getListCellRendererComponent(l, p.getFileName() + "   (" + fileSize(p) + ")", i, s, f);
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && list.getSelectedValue() != null) {
                    open(list.getSelectedValue().toFile());
                }
            }
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createTitledBorder("Saved this session (double-click to play)"));
        JPanel listPanel = new JPanel(new BorderLayout(0, 4));
        listPanel.add(scroll, BorderLayout.CENTER);
        useInVideoButton.setToolTipText("Put the selected recording on a video in the next tab");
        useInVideoButton.setEnabled(false);
        list.addListSelectionListener(e -> useInVideoButton.setEnabled(list.getSelectedValue() != null));
        useInVideoButton.addActionListener(e -> {
            Path p = list.getSelectedValue();
            if (p == null) return;
            if (recorder != null && savedFiles.indexOf(p) == 0) {
                showError("That file is still being recorded. Stop or start a new recording first.");
                return;
            }
            videoPanel.setSong(p);
            tabs.setSelectedComponent(videoPanel);
        });
        detailsButton.setToolTipText("Paste the lyrics of a song and save its details (lyric line times)");
        detailsButton.addActionListener(e -> openDetailsDialog());
        JPanel useRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        useRow.add(detailsButton);
        useRow.add(useInVideoButton);
        listPanel.add(useRow, BorderLayout.SOUTH);
        Theme.muted(detailsLabel);
        detailsLabel.setFont(SongDetailsDialog.devanagariFont(detailsLabel.getFont()));
        bottom.add(listPanel, BorderLayout.CENTER);
        Theme.muted(statusLabel);
        JPanel statusLines = new JPanel(new GridLayout(2, 1, 0, 2)); // recording status, then song details status
        statusLines.add(statusLabel);
        statusLines.add(detailsLabel);
        bottom.add(statusLines, BorderLayout.SOUTH);
        root.add(bottom, BorderLayout.CENTER);
        return root;
    }

    private static JPanel row(JComponent... parts) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        for (JComponent part : parts) p.add(part);
        return p;
    }

    // --- actions ---------------------------------------------------------------

    private void wireActions() {
        browseButton.addActionListener(e -> chooseFolder());
        openFolderButton.addActionListener(e -> openFolder());
        pauseButton.addActionListener(e -> togglePause());
        newButton.addActionListener(e -> newRecording());
        startStopButton.addActionListener(e -> {
            if (recorder == null) startRecording();
            else stopRecording();
        });
        splitBox.addActionListener(e -> updateEnabled());
        formatBox.addActionListener(e -> updateEnabled());
        stopBox.addActionListener(e -> updateEnabled());
    }

    private void openFolder() {
        File dir = new File(folderField.getText().trim());
        if (dir.isDirectory()) open(dir);
        else showError("That folder does not exist yet. It is created when recording starts.");
    }

    private void chooseFolder() {
        JFileChooser chooser = new JFileChooser(folderField.getText().trim());
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Choose where recordings are saved");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            folderField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void startRecording() {
        String folderText = folderField.getText().trim();
        if (folderText.isEmpty()) {
            showError("Choose a folder to save recordings in.");
            return;
        }
        Path folder;
        try {
            folder = Paths.get(folderText).toAbsolutePath();
            Files.createDirectories(folder);
        } catch (IOException | RuntimeException ex) {
            showError("Cannot use that folder: " + ex.getMessage());
            return;
        }
        if (!Files.isWritable(folder)) {
            showError("Cannot write to that folder. Choose another one.");
            return;
        }
        savePrefs();

        long split = splitBox.isSelected() ? minutes(splitMinutes) : 0;
        long stopAfter = stopBox.isSelected() ? minutes(stopMinutes) : 0;
        OutputFormat format = (OutputFormat) formatBox.getSelectedItem();
        int kbps = BITRATES[Math.max(0, bitrateBox.getSelectedIndex())];
        recorder = new Recorder(new RecordSettings(folder, prefixField.getText(), split, stopAfter, format, kbps),
                new UiListener());
        timeLabel.setText("00:00:00");
        fileLabel.setText(" ");
        statusLabel.setText("Starting…");
        updateEnabled();
        recorder.start();
    }

    private void togglePause() {
        if (recorder == null) return;
        boolean pause = !recorder.isPaused();
        recorder.setPaused(pause);
        showPaused(pause);
        statusLabel.setText(pause ? "Paused. Press Resume to continue in the same file." : deviceStatus);
    }

    private void newRecording() {
        if (recorder == null) return;
        recorder.startNewFile();
        showPaused(false);
        timeLabel.setText("00:00:00");
        statusLabel.setText("Previous file saved. Recording into a new file…");
        refreshTray();
    }

    private void showPaused(boolean pause) {
        pauseButton.setText(pause ? "▶ Resume" : "Pause");
        if (pause) Theme.textColor(timeLabel, Theme.WARNING);
        else Theme.plain(timeLabel);
        if (pause) Theme.filled(pauseButton, Theme.WARNING, 0);
        else Theme.plain(pauseButton);
        if (pause) levelMeter.setValue(0);
        refreshTray();
    }

    private void stopRecording() {
        if (recorder != null) {
            statusLabel.setText("Stopping and saving…");
            startStopButton.setEnabled(false);
            recorder.stop();
        }
    }

    private void exit() {
        savePrefs();
        Recorder r = recorder;
        if (r != null) {
            try {
                r.stopAndWait(5000); // let the file be finished properly
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        songDetails.shutdown();
        videoPanel.cancelIfBusy(); // a half-made video is deleted, not left behind
        videoPanel.closePreview();
        if (tray != null) tray.remove();
        dispose();
        System.exit(0);
    }

    private void updateEnabled() {
        boolean idle = recorder == null;
        folderField.setEnabled(idle);
        browseButton.setEnabled(idle);
        prefixField.setEnabled(idle);
        formatBox.setEnabled(idle);
        boolean mp3 = formatBox.getSelectedItem() == OutputFormat.MP3;
        wavNote.setVisible(!mp3);
        bitrateLabel.setVisible(mp3);
        bitrateBox.setVisible(mp3);
        bitrateBox.setEnabled(idle);
        splitBox.setEnabled(idle);
        stopBox.setEnabled(idle);
        splitMinutes.setEnabled(idle && splitBox.isSelected());
        stopMinutes.setEnabled(idle && stopBox.isSelected());
        startStopButton.setEnabled(true);
        pauseButton.setEnabled(!idle);
        newButton.setEnabled(!idle);
        if (idle) showPaused(false);
        startStopButton.setText(idle ? "● Start recording" : "■ Stop");
        Theme.filled(startStopButton, idle ? Theme.RECORD : Theme.DARK, 3);
        if (idle) levelMeter.setValue(0);
        refreshTray();
    }

    /** Hops every recorder callback onto the Swing thread. */
    private final class UiListener implements Recorder.Listener {
        @Override
        public void onDevice(String deviceName, String format) {
            SwingUtilities.invokeLater(() -> {
                deviceStatus = "Recording from: " + deviceName + "  (" + format + ")";
                if (recorder == null || !recorder.isPaused()) statusLabel.setText(deviceStatus);
            });
        }

        @Override
        public void onFileStarted(Path file) {
            SwingUtilities.invokeLater(() -> {
                savedFiles.add(0, file);
                if (savedFiles.size() > 1 && recorder != null && !recorder.isPaused()) statusLabel.setText(deviceStatus);
            });
        }

        @Override
        public void onProgress(long elapsedMs, Path file, long fileBytes, float peak) {
            SwingUtilities.invokeLater(() -> {
                timeLabel.setText(hms(elapsedMs));
                fileLabel.setText(file.getFileName() + "  —  " + human(fileBytes));
                // perceptual scale: -60 dB .. 0 dB
                int pct = peak <= 0.001f ? 0 : (int) Math.max(0, Math.min(100, 100 + 20 * Math.log10(peak) * 100 / 60));
                levelMeter.setValue(pct);
                // keep the growing file's size current: only its row (the newest, at the top), once a second
                if (elapsedMs / 1000 != lastListRefreshSecond && !savedFiles.isEmpty()) {
                    lastListRefreshSecond = elapsedMs / 1000;
                    Rectangle row = savedList.getCellBounds(0, 0);
                    if (row != null) savedList.repaint(row);
                }
                refreshTray();
            });
        }

        @Override
        public void onStatus(String message) {
            SwingUtilities.invokeLater(() -> statusLabel.setText(message));
        }

        @Override
        public void onStopped(List<Path> files, String error) {
            SwingUtilities.invokeLater(() -> {
                recorder = null;
                updateEnabled();
                savedList.repaint(); // sizes are final now
                if (error != null) {
                    statusLabel.setText("Stopped: " + error);
                    showError("Recording stopped.\n\n" + error
                            + (files.isEmpty() ? "" : "\n\nWhat was recorded before this is saved."));
                } else if (files.isEmpty()) {
                    statusLabel.setText("Stopped. Nothing was saved.");
                } else {
                    statusLabel.setText("Saved " + files.size() + (files.size() == 1 ? " file" : " files")
                            + " in " + files.get(0).getParent());
                    if (detailsBox.isSelected() && detailsAvailable) {
                        for (Path f : files) songDetails.submitAuto(f, (SongDetails.Language) languageBox.getSelectedItem());
                    }
                    if (tray != null && !isVisible()) tray.notify(statusLabel.getText());
                }
            });
        }
    }

    // --- song details ----------------------------------------------------------

    /** Python + faster-whisper are looked for once, off the Swing thread (starting Python takes a moment). */
    private void checkSongDetails() {
        detailsButton.setEnabled(false);
        Thread t = new Thread(() -> {
            boolean ok = SongDetails.available();
            SwingUtilities.invokeLater(() -> {
                detailsAvailable = ok;
                detailsButton.setEnabled(ok);
                if (!ok) {
                    detailsBox.setEnabled(false);
                    languageBox.setEnabled(false);
                    String why = "Needs Python with faster-whisper (pip install faster-whisper)";
                    detailsBox.setToolTipText(why);
                    detailsButton.setToolTipText(why);
                }
            });
        }, "song-details-check");
        t.setDaemon(true);
        t.start();
    }

    private void openDetailsDialog() {
        Path selected = savedList.getSelectedValue();
        if (selected != null && recorder != null && savedFiles.indexOf(selected) == 0) {
            showError("That file is still being recorded. Stop or start a new recording first.");
            return;
        }
        new SongDetailsDialog(this, selected, (SongDetails.Language) languageBox.getSelectedItem(), r -> {
            songDetails.submit(r.song(), r.language(), r.force());
            detailsLabel.setText("Song details queued: " + r.song().getFileName());
        }).setVisible(true);
    }

    private final class DetailsListener implements SongDetails.Listener {
        @Override
        public void onProgress(Path song, String text) {
            SwingUtilities.invokeLater(() -> {
                Theme.muted(detailsLabel);
                detailsLabel.setText("Song details for " + song.getFileName() + ": " + text
                        + (songDetails.pending() > 1 ? "  (" + (songDetails.pending() - 1) + " more waiting)" : ""));
            });
        }

        @Override
        public void onDone(Path song, Path details, String summary) {
            SwingUtilities.invokeLater(() -> detailsLabel.setText(summary.startsWith("SKIP")
                    ? "No song details for " + song.getFileName() + ": " + summary.substring(5)
                    : "Saved " + details.getFileName() + "  (" + summary + ")"));
        }

        @Override
        public void onFailed(Path song, String error) {
            SwingUtilities.invokeLater(() -> {
                detailsLabel.setText("Song details for " + song.getFileName() + " failed: " + error);
                Theme.danger(detailsLabel);
            });
        }
    }

    // --- helpers ---------------------------------------------------------------

    private void loadPrefs() {
        String defaultFolder = Paths.get(System.getProperty("user.home"), "Music", "Recordings").toString();
        folderField.setText(PREFS.get("folder", defaultFolder));
        prefixField.setText(PREFS.get("prefix", "Recording"));
        splitBox.setSelected(PREFS.getBoolean("split", false));
        splitMinutes.setValue(PREFS.getInt("splitMinutes", 60));
        stopBox.setSelected(PREFS.getBoolean("stop", false));
        // "outputFormat", not the old "format" key: choices saved before MP3 existed are ignored
        try {
            formatBox.setSelectedItem(OutputFormat.valueOf(PREFS.get("outputFormat", "MP3")));
        } catch (IllegalArgumentException ignored) {
            formatBox.setSelectedItem(OutputFormat.WAV);
        }
        bitrateBox.setSelectedIndex(Math.min(BITRATES.length - 1, Math.max(0, PREFS.getInt("bitrateIndex", 1))));
        stopMinutes.setValue(PREFS.getInt("stopMinutes", 30));
        detailsBox.setSelected(PREFS.getBoolean("songDetails", true));
        try {
            languageBox.setSelectedItem(SongDetails.Language.valueOf(PREFS.get("songLanguage", "AUTO")));
        } catch (IllegalArgumentException ignored) {
            languageBox.setSelectedItem(SongDetails.Language.AUTO);
        }
    }

    private void savePrefs() {
        PREFS.put("folder", folderField.getText().trim());
        PREFS.put("prefix", prefixField.getText().trim());
        PREFS.putBoolean("split", splitBox.isSelected());
        PREFS.putInt("splitMinutes", (Integer) splitMinutes.getValue());
        PREFS.putBoolean("stop", stopBox.isSelected());
        PREFS.put("outputFormat", ((OutputFormat) formatBox.getSelectedItem()).name());
        PREFS.putInt("bitrateIndex", bitrateBox.getSelectedIndex());
        PREFS.putInt("stopMinutes", (Integer) stopMinutes.getValue());
        PREFS.putBoolean("songDetails", detailsBox.isSelected());
        PREFS.put("songLanguage", ((SongDetails.Language) languageBox.getSelectedItem()).name());
    }

    private static long minutes(JSpinner s) {
        return ((Integer) s.getValue()) * 60_000L;
    }

    private void open(File f) {
        try {
            Desktop.getDesktop().open(f);
        } catch (IOException | RuntimeException ex) {
            showError("Could not open " + f + ": " + ex.getMessage());
        }
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "System Audio Recorder", JOptionPane.WARNING_MESSAGE);
    }

    private static String fileSize(Path p) {
        try {
            return human(Files.size(p));
        } catch (IOException e) {
            return "missing";
        }
    }

    static String human(long bytes) {
        if (bytes < 1024 * 1024) return String.format("%.0f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    static String hms(long ms) {
        long s = ms / 1000;
        return String.format("%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }
}
