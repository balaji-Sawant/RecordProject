package com.systemrecorder.ui;

import com.systemrecorder.details.SongDetails;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Consumer;

/**
 * "Song details…": choose a song, paste its lyrics (optional), and queue the details file. With lyrics,
 * the details hold the real lyric lines with their times instead of the speech tool's spelling.
 */
final class SongDetailsDialog extends JDialog {

    /** What to queue: the song, its language, and whether to recognise the words again. */
    record Request(Path song, SongDetails.Language language, boolean force) {
    }

    private final JTextField songField = new JTextField(42);
    private final JTextArea lyrics = new JTextArea(16, 52);
    private final JComboBox<SongDetails.Language> languageBox = new JComboBox<>(SongDetails.Language.values());
    private final JCheckBox againBox = new JCheckBox("Listen again (only if the words were heard badly)");
    private final JLabel note = new JLabel(" ");

    SongDetailsDialog(Window owner, Path song, SongDetails.Language language, Consumer<Request> onCreate) {
        super(owner, "Song details", ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        languageBox.setSelectedItem(language);
        lyrics.setLineWrap(true);
        lyrics.setWrapStyleWord(true);
        lyrics.setFont(devanagariFont(lyrics.getFont()));
        songField.setFont(devanagariFont(songField.getFont()));

        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(new EmptyBorder(14, 14, 14, 14));
        JLabel intro = new JLabel("<html>Saves <b>song.details.json</b> next to the song: each lyric line with its start and end"
                + " time, every heard word, silences and tempo. Video work on the song can then use it"
                + " instead of listening to the song again.<br>Takes about 3 minutes per minute of song,"
                + " in the background.</html>");
        intro.setPreferredSize(new Dimension(560, 64));
        root.add(intro, BorderLayout.NORTH);

        JPanel middle = new JPanel(new BorderLayout(0, 8));
        JPanel songRow = new JPanel(new BorderLayout(6, 0));
        songRow.add(new JLabel("Song:"), BorderLayout.WEST);
        songRow.add(songField, BorderLayout.CENTER);
        // a typed path loads that song's saved lyrics too, so Create never wipes them by accident
        songField.addActionListener(e -> loadTyped());
        songField.addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                loadTyped();
            }
        });
        JButton browse = new JButton("Browse…");
        browse.addActionListener(e -> browse());
        songRow.add(browse, BorderLayout.EAST);
        middle.add(songRow, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(lyrics);
        scroll.setBorder(BorderFactory.createTitledBorder("Lyrics (optional: paste them for exact lines; headings like [Chorus] or कडवे १ are fine)"));
        middle.add(scroll, BorderLayout.CENTER);
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        options.add(new JLabel("Language:"));
        options.add(languageBox);
        options.add(Box.createHorizontalStrut(12));
        options.add(againBox);
        middle.add(options, BorderLayout.SOUTH);
        root.add(middle, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout());
        Theme.muted(note);
        bottom.add(note, BorderLayout.WEST);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        JButton cancel = new JButton("Cancel");
        JButton create = new JButton("Create details");
        Theme.filled(create, Theme.ACCENT, 0);
        cancel.addActionListener(e -> dispose());
        create.addActionListener(e -> {
            Request r = save();
            if (r != null) {
                dispose();
                onCreate.accept(r);
            }
        });
        buttons.add(cancel);
        buttons.add(create);
        bottom.add(buttons, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().setDefaultButton(create);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        if (song != null) setSong(song);
        pack();
        setLocationRelativeTo(owner);
    }

    private void browse() {
        String now = songField.getText().trim();
        JFileChooser c = new JFileChooser(now.isEmpty() ? null : Paths.get(now).getParent().toFile());
        c.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "Songs (mp3, wav, m4a, ogg, flac)", "mp3", "wav", "m4a", "ogg", "flac", "aac"));
        if (c.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) setSong(c.getSelectedFile().toPath());
    }

    private Path loaded;

    private void loadTyped() {
        String t = songField.getText().trim().replace("\"", "");
        try {
            Path p = t.isEmpty() ? null : Paths.get(t);
            if (p != null && Files.isRegularFile(p) && !p.equals(loaded)) setSong(p);
        } catch (RuntimeException ignored) {
            // not a valid path yet
        }
    }

    private void setSong(Path song) {
        loaded = song;
        songField.setText(song.toString());
        Path lf = SongDetails.lyricsFile(song);
        try {
            lyrics.setText(Files.isRegularFile(lf) ? Files.readString(lf, StandardCharsets.UTF_8) : "");
            lyrics.setCaretPosition(0);
        } catch (IOException e) {
            lyrics.setText("");
        }
        boolean has = Files.isRegularFile(SongDetails.detailsFile(song));
        note.setText(has ? "Details exist already; new lyrics are matched in seconds." : " ");
    }

    /** Writes the lyrics next to the song and returns what to queue, or null if something is wrong. */
    private Request save() {
        String text = songField.getText().trim().replace("\"", "");
        Path song = text.isEmpty() ? null : Paths.get(text);
        if (song == null || !Files.isRegularFile(song)) {
            JOptionPane.showMessageDialog(this, "Choose the song file first.", "Song details", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        Path lf = SongDetails.lyricsFile(song);
        try {
            String words = lyrics.getText().strip();
            if (!words.isEmpty()) Files.writeString(lf, words + System.lineSeparator(), StandardCharsets.UTF_8);
            else Files.deleteIfExists(lf);
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "Could not save the lyrics next to the song:\n" + e.getMessage(),
                    "Song details", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return new Request(song, (SongDetails.Language) languageBox.getSelectedItem(), againBox.isSelected());
    }

    /** Segoe UI (FlatLaf's font) has no Marathi/Hindi letters; Nirmala UI does and ships with Windows. */
    static Font devanagariFont(Font base) {
        Font n = new Font("Nirmala UI", Font.PLAIN, base.getSize() + 1);
        return n.getFamily().equals("Nirmala UI") ? n : base;
    }
}
