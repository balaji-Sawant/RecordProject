package com.systemrecorder.ui.fx;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * A sound level bar that moves smoothly: it rises quickly, falls gently like a real VU
 * meter, and keeps a thin peak marker that holds for a moment and then drifts down.
 * Green → amber → red from quiet to loud. Animates only while the level is changing.
 */
public class LevelMeter extends JComponent {

    private static final Color GREEN = new Color(0x22C55E);
    private static final Color AMBER = new Color(0xF59E0B);
    private static final Color RED = new Color(0xEF4444);

    private double target;      // 0..1, last value set
    private double shown;       // 0..1, what is drawn
    private double peak;        // 0..1
    private long peakSetAt;
    private boolean animating;
    private long lastPaint;
    private BufferedImage trackImage, fillImage; // pre-drawn bar at screen resolution
    private Color cachedTrack;

    public LevelMeter() {
        setPreferredSize(new Dimension(300, 16));
    }

    /** 0..100, like a JProgressBar. */
    public void setValue(int percent) {
        target = Math.max(0, Math.min(100, percent)) / 100.0;
        if (target >= peak) {
            peak = target;
            peakSetAt = System.nanoTime();
        }
        if (!animating) {
            animating = true;
            Animator.loop(this::step);
        }
    }

    private boolean step() {
        double speed = target > shown ? 0.45 : 0.10; // fast up, slow down
        shown = Animator.approach(shown, target, speed);
        if (System.nanoTime() - peakSetAt > 900_000_000L) {
            peak = Math.max(shown, peak - 0.012); // hold ~1 s, then drift down
        }
        boolean settled = shown == target && peak <= shown + 0.001;
        // the bar runs for as long as sound plays: 30 fps is smooth enough and halves the drawing
        long now = System.nanoTime();
        if (settled || now - lastPaint >= 30_000_000L) {
            lastPaint = now;
            repaint();
        }
        if (settled) animating = false;
        return !settled;
    }

    @Override
    protected void paintComponent(Graphics g) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        Graphics2D g2 = (Graphics2D) g.create();
        // Work in real screen pixels: the bar is drawn once into images at screen resolution
        // and then just copied each frame, which is far cheaper than antialiased gradients.
        AffineTransform t = g2.getTransform();
        double sx = t.getScaleX(), sy = t.getScaleY();
        int pw = (int) Math.ceil(w * sx), ph = (int) Math.ceil(h * sy);
        Color track = UIManager.getColor("ProgressBar.background");
        if (track == null) track = new Color(0xD1D5DB);
        if (trackImage == null || trackImage.getWidth() != pw || trackImage.getHeight() != ph || !track.equals(cachedTrack)) {
            buildImages(pw, ph, sx, sy, w, h, track);
        }
        g2.setTransform(AffineTransform.getTranslateInstance(Math.round(t.getTranslateX()), Math.round(t.getTranslateY())));
        g2.drawImage(trackImage, 0, 0, null);
        int fillW = (int) Math.round(pw * shown);
        if (fillW > 0) g2.drawImage(fillImage, 0, 0, fillW, ph, 0, 0, fillW, ph, null);
        if (peak > 0.02) {
            int mw = Math.max(2, (int) Math.round(2 * sx));
            int px = (int) Math.round(pw * peak);
            g2.setColor(peak > 0.85 ? RED : new Color(255, 255, 255, 220));
            int inset = (int) Math.round(2 * sy);
            g2.fillRect(Math.max(0, Math.min(pw - mw, px - mw / 2)), inset, mw, ph - 2 * inset);
        }
        g2.dispose();
    }

    private void buildImages(int pw, int ph, double sx, double sy, int w, int h, Color track) {
        cachedTrack = track;
        double arc = Math.min(h, 10);
        trackImage = new BufferedImage(pw, ph, BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = trackImage.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.scale(sx, sy);
        g.setColor(track);
        g.fill(new RoundRectangle2D.Double(0, 0, w, h, arc, arc));
        g.dispose();

        fillImage = new BufferedImage(pw, ph, BufferedImage.TYPE_INT_ARGB_PRE);
        g = fillImage.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.scale(sx, sy);
        // colour is fixed along the bar, so louder = more amber/red shows
        g.setPaint(new LinearGradientPaint(0, 0, w, 0,
                new float[]{0f, 0.65f, 0.85f, 1f}, new Color[]{GREEN, GREEN, AMBER, RED}));
        g.fill(new RoundRectangle2D.Double(0, 0, w, h, arc, arc));
        // glossy highlight on the top half
        g.setPaint(new GradientPaint(0, 0, new Color(255, 255, 255, 70), 0, h / 2f, new Color(255, 255, 255, 0)));
        g.fill(new RoundRectangle2D.Double(0, 0, w, h / 2.0, arc, arc));
        g.dispose();
    }
}
