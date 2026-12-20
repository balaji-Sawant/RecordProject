package com.systemrecorder.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatLightLaf;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;

import javax.swing.*;
import java.awt.*;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * The app's look: FlatLaf with a blue accent, rounded controls and coloured main buttons
 * (red = record, blue = create, green = preview), in Light, Dark or "Match Windows" mode.
 *
 * <p>Colours that must differ between light and dark (hint grey, error red, disabled
 * button fill, section titles) are UI defaults named {@code App.*}, referenced from
 * FlatLaf styles as {@code $App.…}. FlatLaf re-reads styles on a theme switch, so every
 * label follows without being touched. Keep all colours here.
 */
public final class Theme {

    public enum Mode {
        LIGHT("Light"), DARK("Dark"), SYSTEM("Match Windows");

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    // the same in both modes: strong enough on light and dark backgrounds
    public static final Color ACCENT = new Color(0x2563EB);   // blue: main action
    public static final Color RECORD = new Color(0xDC2626);   // red: start recording
    public static final Color SUCCESS = new Color(0x16A34A);  // green: preview, level meter
    public static final Color WARNING = new Color(0xD97706);  // amber: paused
    public static final Color DARK = new Color(0x374151);     // slate: stop

    private static final Preferences PREFS = Preferences.userNodeForPackage(Theme.class);
    private static Mode mode = Mode.LIGHT;
    private static boolean darkNow;
    private static Timer windowsWatcher;

    private Theme() {
    }

    /** Call once on the Swing thread, before any window is created. */
    public static void install() {
        try {
            mode = Mode.valueOf(PREFS.get("themeMode", Mode.LIGHT.name()));
        } catch (IllegalArgumentException e) {
            mode = Mode.LIGHT;
        }
        try {
            applyLaf(wantDark());
        } catch (RuntimeException | LinkageError e) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // default look is fine
            }
        }
        watchWindows();
    }

    public static Mode mode() {
        return mode;
    }

    /** Switches the whole app (all open windows) to {@code m} at once. */
    public static void setMode(Mode m) {
        mode = m;
        PREFS.put("themeMode", m.name());
        switchIfNeeded();
        watchWindows();
    }

    private static boolean wantDark() {
        return switch (mode) {
            case LIGHT -> false;
            case DARK -> true;
            case SYSTEM -> windowsUsesDark();
        };
    }

    private static void switchIfNeeded() {
        boolean dark = wantDark();
        if (dark == darkNow && FlatLaf.isLafDark() == dark) return;
        applyLaf(dark);
        FlatLaf.updateUI(); // every open window, including the preview and dialogs
    }

    /** "Match Windows": re-checks the Windows setting every few seconds. */
    private static void watchWindows() {
        if (windowsWatcher == null) {
            windowsWatcher = new Timer(3000, e -> switchIfNeeded());
        }
        if (mode == Mode.SYSTEM) windowsWatcher.start();
        else windowsWatcher.stop();
    }

    /** Windows' "Choose your app mode" setting; light if it can't be read. */
    static boolean windowsUsesDark() {
        try {
            return Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER,
                    "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme") == 0;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static void applyLaf(boolean dark) {
        FlatLaf.setGlobalExtraDefaults(Map.of("@accentColor", dark ? "#3b82f6" : hex(ACCENT)));
        if (dark) FlatDarkLaf.setup();
        else FlatLightLaf.setup();
        darkNow = dark;

        UIManager.put("Button.arc", 10);
        UIManager.put("Component.arc", 8);
        UIManager.put("TextComponent.arc", 8);
        UIManager.put("ProgressBar.arc", 8);
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("TabbedPane.tabHeight", 34);
        UIManager.put("TabbedPane.showTabSeparators", true);
        UIManager.put("TabbedPane.tabSelectionHeight", 3);
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("ScrollBar.thumbInsets", new Insets(2, 2, 2, 2));
        Font base = UIManager.getFont("defaultFont");
        if (base != null) {
            UIManager.put("TitledBorder.font", base.deriveFont(Font.BOLD));
            UIManager.put("TabbedPane.font", base.deriveFont(Font.BOLD));
        }
        // the mode-dependent colours
        UIManager.put("TitledBorder.titleColor", new Color(dark ? 0x60A5FA : 0x2563EB));
        UIManager.put("App.mutedForeground", new Color(dark ? 0x9CA3AF : 0x6B7280));
        UIManager.put("App.dangerForeground", new Color(dark ? 0xF87171 : 0xB91C1C));
        UIManager.put("App.filledDisabledBackground", new Color(dark ? 0x3F4652 : 0xE5E7EB));
        UIManager.put("App.filledDisabledText", new Color(dark ? 0x7B8494 : 0x9CA3AF));
    }

    // --- styling helpers (they survive theme switches) ----------------------------

    /** A filled button in {@code color} with white bold text; greys out when disabled. */
    public static void filled(AbstractButton b, Color color, float sizeDelta) {
        if (b instanceof com.systemrecorder.ui.fx.FancyButton fb) {
            // animated pill (hover glow, lift, press); the style only sets the font
            fb.setFill(color);
            fb.putClientProperty(FlatClientProperties.STYLE, "font:bold " + (sizeDelta >= 0 ? "+" : "") + (int) sizeDelta);
            return;
        }
        String c = hex(color);
        b.putClientProperty(FlatClientProperties.STYLE,
                "background:" + c + ";foreground:#ffffff;"
                        + "hoverBackground:darken(" + c + ",7%);pressedBackground:darken(" + c + ",14%);"
                        + "focusedBackground:" + c + ";borderWidth:0;focusWidth:0;innerFocusWidth:0;"
                        // without a border a disabled button would vanish into the panel; keep a grey pill
                        + "disabledBackground:$App.filledDisabledBackground;disabledText:$App.filledDisabledText;"
                        + "font:bold " + (sizeDelta >= 0 ? "+" : "") + (int) sizeDelta);
    }

    /** Back to the normal outlined button. */
    public static void plain(JComponent c) {
        if (c instanceof com.systemrecorder.ui.fx.FancyButton fb) fb.setFill(null);
        c.putClientProperty(FlatClientProperties.STYLE, null);
    }

    /** Soft grey text for hints and status lines. */
    public static void muted(JComponent c) {
        c.putClientProperty(FlatClientProperties.STYLE, "foreground:$App.mutedForeground");
    }

    /** Red text for errors. */
    public static void danger(JComponent c) {
        c.putClientProperty(FlatClientProperties.STYLE, "foreground:$App.dangerForeground");
    }

    /** Fixed-colour text (e.g. amber "paused" timer). */
    public static void textColor(JComponent c, Color color) {
        c.putClientProperty(FlatClientProperties.STYLE, "foreground:" + hex(color));
    }

    public static void barColor(JProgressBar bar, Color color) {
        bar.putClientProperty(FlatClientProperties.STYLE, "foreground:" + hex(color));
    }

    static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }
}
