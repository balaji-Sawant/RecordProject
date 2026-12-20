package com.systemrecorder.ui.fx;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

/**
 * Fades a panel in while sliding it up a few pixels (tab switches, opening the preview).
 *
 * <p>It works on a snapshot shown in the window's glass pane for ~220 ms, then removes
 * itself. Nothing wraps the panel permanently: a {@code JLayer} wrapper made every
 * later repaint inside the tab (level meter, timer) redraw from the tab pane down,
 * which cost real CPU while recording.
 */
public final class FadeLayer extends JComponent {

    private static final int MS = 220;
    private static final int SLIDE = 10;

    private final JComponent target;
    private final Component previousGlass;
    private final JRootPane root;
    private BufferedImage snapshot;
    private float alpha;
    private double offset = SLIDE;

    private FadeLayer(JRootPane root, JComponent target, Component previousGlass) {
        this.root = root;
        this.target = target;
        this.previousGlass = previousGlass;
        setOpaque(false);
    }

    /** Fades {@code target} in. Safe to call when it isn't showing (does nothing). */
    public static void fadeIn(JComponent target) {
        JRootPane root = SwingUtilities.getRootPane(target);
        if (root == null || !target.isShowing()) return;
        Component previous = root.getGlassPane();
        if (previous instanceof FadeLayer running) {
            previous = running.previousGlass;
            running.finish();
        }
        FadeLayer f = new FadeLayer(root, target, previous);
        root.setGlassPane(f);
        f.setVisible(true); // covers the panel with its background at once: no flash of the unfaded panel
        // snapshot after the panel has been laid out for its new size/tab
        SwingUtilities.invokeLater(f::start);
    }

    private void start() {
        if (root.getGlassPane() != this) return;
        int w = target.getWidth(), h = target.getHeight();
        if (w <= 0 || h <= 0 || !target.isShowing()) {
            finish();
            return;
        }
        AffineTransform dt = root.getGraphicsConfiguration() == null ? new AffineTransform()
                : root.getGraphicsConfiguration().getDefaultTransform();
        double sx = dt.getScaleX(), sy = dt.getScaleY();
        snapshot = new BufferedImage((int) Math.ceil(w * sx), (int) Math.ceil(h * sy), BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = snapshot.createGraphics();
        g.scale(sx, sy);
        target.paint(g);
        g.dispose();
        Animator.tween(MS, t -> {
            alpha = (float) t;
            offset = SLIDE * (1 - t);
            repaint();
        }, this::finish);
    }

    private void finish() {
        if (root.getGlassPane() == this) {
            setVisible(false);
            root.setGlassPane(previousGlass);
            previousGlass.setVisible(false);
        }
        snapshot = null;
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (!target.isShowing() || target.getParent() == null) return;
        Rectangle r = SwingUtilities.convertRectangle(target.getParent(), target.getBounds(), this);
        Graphics2D g2 = (Graphics2D) g.create();
        Color bg = target.getBackground() != null ? target.getBackground() : UIManager.getColor("Panel.background");
        g2.setColor(bg);
        g2.fillRect(r.x, r.y, r.width, r.height);
        if (snapshot != null) {
            g2.clipRect(r.x, r.y, r.width, r.height);
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0f, Math.min(1f, alpha))));
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(snapshot, r.x, (int) Math.round(r.y + offset), r.width, r.height, null);
        }
        g2.dispose();
    }
}
