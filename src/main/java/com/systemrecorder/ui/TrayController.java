package com.systemrecorder.ui;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;

/**
 * The notification-area icon. It shows the state at a glance (grey dot = idle,
 * red dot = recording, amber bars = paused), the timer in its tooltip, and a right-click
 * menu with the main controls. Double-click opens the window.
 *
 * <p>Tray events arrive on the AWT event thread, the same thread Swing uses.
 */
final class TrayController {

    enum State { IDLE, RECORDING, PAUSED }

    /** What the menu items do; MainWindow implements these. */
    interface Actions {
        void showWindow();
        void startOrStop();
        void togglePause();
        void newRecording();
        void openFolder();
        void exitApp();
    }

    private static final String APP = "System Audio Recorder";

    private final TrayIcon icon;
    private final MenuItem startStop = new MenuItem("Start recording");
    private final MenuItem pause = new MenuItem("Pause");
    private final MenuItem newRec = new MenuItem("New recording");
    private final Image idleImage;
    private final Image recordingImage;
    private final Image pausedImage;
    private State state;
    private String lastTooltip = "";

    private TrayController(Actions actions) throws AWTException {
        Dimension size = SystemTray.getSystemTray().getTrayIconSize();
        idleImage = draw(size, State.IDLE);
        recordingImage = draw(size, State.RECORDING);
        pausedImage = draw(size, State.PAUSED);

        PopupMenu menu = new PopupMenu();
        MenuItem show = new MenuItem("Show window");
        MenuItem folder = new MenuItem("Open recordings folder");
        MenuItem exit = new MenuItem("Exit");
        show.addActionListener(e -> actions.showWindow());
        startStop.addActionListener(e -> actions.startOrStop());
        pause.addActionListener(e -> actions.togglePause());
        newRec.addActionListener(e -> actions.newRecording());
        folder.addActionListener(e -> actions.openFolder());
        exit.addActionListener(e -> actions.exitApp());
        menu.add(show);
        menu.addSeparator();
        menu.add(startStop);
        menu.add(pause);
        menu.add(newRec);
        menu.addSeparator();
        menu.add(folder);
        menu.addSeparator();
        menu.add(exit);

        icon = new TrayIcon(idleImage, APP, menu);
        icon.setImageAutoSize(true);
        icon.addActionListener(e -> actions.showWindow()); // double-click on Windows
        icon.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() == MouseEvent.BUTTON1 && e.getClickCount() == 1) {
                    actions.showWindow();
                }
            }
        });
        SystemTray.getSystemTray().add(icon);
        setState(State.IDLE, null);
    }

    /** Adds the icon, or returns null if this desktop has no notification area. */
    static TrayController install(Actions actions) {
        if (!SystemTray.isSupported()) {
            return null;
        }
        try {
            return new TrayController(actions);
        } catch (AWTException | RuntimeException e) {
            return null;
        }
    }

    /** Updates the icon, menu and tooltip. {@code timer} is shown in the tooltip, may be null. */
    void setState(State newState, String timer) {
        if (newState != state) {
            state = newState;
            icon.setImage(switch (newState) {
                case IDLE -> idleImage;
                case RECORDING -> recordingImage;
                case PAUSED -> pausedImage;
            });
            startStop.setLabel(newState == State.IDLE ? "Start recording" : "Stop and save");
            pause.setLabel(newState == State.PAUSED ? "Resume" : "Pause");
            pause.setEnabled(newState != State.IDLE);
            newRec.setEnabled(newState != State.IDLE);
        }
        String tip = switch (newState) {
            case IDLE -> APP + " - ready";
            case RECORDING -> APP + " - recording" + (timer == null ? "" : " " + timer);
            case PAUSED -> APP + " - paused" + (timer == null ? "" : " at " + timer);
        };
        if (!tip.equals(lastTooltip)) {
            icon.setToolTip(tip);
            lastTooltip = tip;
        }
    }

    void notify(String message) {
        icon.displayMessage(APP, message, TrayIcon.MessageType.INFO);
    }

    void remove() {
        SystemTray.getSystemTray().remove(icon);
    }

    /** Draws the icon at the tray's own size, so it stays sharp at any display scaling. */
    private static Image draw(Dimension size, State s) {
        int w = Math.max(16, size.width);
        int h = Math.max(16, size.height);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int pad = Math.max(1, w / 10);
        int d = Math.min(w, h) - 2 * pad;
        // white ring so the dot shows on both dark and light taskbars
        g.setColor(Color.WHITE);
        g.fillOval(pad, pad, d, d);
        int inset = Math.max(1, d / 8);
        int x = pad + inset, y = pad + inset, id = d - 2 * inset;
        switch (s) {
            case IDLE -> {
                g.setColor(new Color(0x707070));
                g.fillOval(x, y, id, id);
            }
            case RECORDING -> {
                g.setColor(new Color(0xD50000));
                g.fillOval(x, y, id, id);
            }
            case PAUSED -> {
                g.setColor(new Color(0xF29900));
                g.fillOval(x, y, id, id);
                g.setColor(Color.WHITE);
                int barW = Math.max(2, id / 5);
                int barH = id / 2;
                int top = y + (id - barH) / 2;
                int cx = x + id / 2;
                g.fillRect(cx - barW - barW / 2, top, barW, barH);
                g.fillRect(cx + barW / 2, top, barW, barH);
            }
        }
        g.dispose();
        return img;
    }
}
