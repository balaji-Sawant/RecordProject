package com.systemrecorder.ui.fx;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;

/**
 * The "on air" light next to the timer: a red dot that breathes with an expanding glow
 * ring while recording, a steady amber dot while paused, nothing when idle.
 */
public class PulseDot extends JComponent {

    public enum State { IDLE, RECORDING, PAUSED }

    private static final Color RED = new Color(0xEF4444);
    private static final Color AMBER = new Color(0xF59E0B);
    private static final long PERIOD_NS = 1_400_000_000L;

    private State state = State.IDLE;
    private long startedAt;
    private boolean looping;
    private long lastPaint;

    public PulseDot() {
        setPreferredSize(new Dimension(26, 26));
        setOpaque(false);
    }

    public void setState(State s) {
        if (s == state) return;
        state = s;
        repaint();
        if (s == State.RECORDING && !looping) {
            looping = true;
            startedAt = System.nanoTime();
            Animator.loop(() -> {
                long now = System.nanoTime();
                if (now - lastPaint >= 30_000_000L) { // ~30 fps is plenty for a slow pulse
                    lastPaint = now;
                    repaint();
                }
                boolean keep = state == State.RECORDING && isShowing();
                if (!keep) looping = false;
                return keep;
            });
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (state == State.IDLE) return;
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double cx = getWidth() / 2.0, cy = getHeight() / 2.0;
        double r = Math.min(getWidth(), getHeight()) / 2.0 - 1;
        double core = r * 0.42;
        if (state == State.PAUSED) {
            g2.setColor(AMBER);
            g2.fill(new Ellipse2D.Double(cx - core, cy - core, core * 2, core * 2));
        } else {
            double t = ((System.nanoTime() - startedAt) % PERIOD_NS) / (double) PERIOD_NS; // 0..1
            // glow ring grows outward and fades
            double ring = core + (r - core) * t;
            g2.setColor(new Color(RED.getRed(), RED.getGreen(), RED.getBlue(), (int) (150 * (1 - t))));
            g2.fill(new Ellipse2D.Double(cx - ring, cy - ring, ring * 2, ring * 2));
            // the dot itself breathes slightly
            double breathe = core * (1 + 0.10 * Math.sin(t * Math.PI * 2));
            g2.setColor(RED);
            g2.fill(new Ellipse2D.Double(cx - breathe, cy - breathe, breathe * 2, breathe * 2));
            g2.setColor(new Color(255, 255, 255, 110));
            g2.fill(new Ellipse2D.Double(cx - breathe * 0.45, cy - breathe * 0.6, breathe * 0.6, breathe * 0.5));
        }
        g2.dispose();
    }
}
