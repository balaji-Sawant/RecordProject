package com.systemrecorder.ui.fx;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;

/**
 * A button that, when given a fill colour, paints itself as a rounded coloured pill with
 * smooth effects: the colour eases darker and a soft shadow grows on hover, it lifts a
 * pixel, and it presses down when clicked. With no fill it is an ordinary themed button.
 */
public class FancyButton extends JButton {

    private static final int ARC = 12;

    private Color fill;          // null = normal FlatLaf button
    private double hover;        // 0..1, animated
    private double press;        // 0..1, animated
    private boolean mouseIn;
    private boolean mouseDown;
    private boolean animating;

    public FancyButton(String text) {
        super(text);
        MouseAdapter m = new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                mouseIn = true;
                animate();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                mouseIn = false;
                mouseDown = false;
                animate();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                mouseDown = true;
                animate();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                mouseDown = false;
                animate();
            }
        };
        addMouseListener(m);
    }

    /** Colour to fill with, or null for a normal button. */
    public void setFill(Color c) {
        fill = c;
        boolean custom = c != null;
        setContentAreaFilled(!custom);
        setBorderPainted(!custom);
        setFocusPainted(!custom);
        setOpaque(false);
        repaint();
    }

    public Color getFill() {
        return fill;
    }

    private void animate() {
        if (animating) return;
        animating = true;
        Animator.loop(() -> {
            double h = Animator.approach(hover, mouseIn && isEnabled() ? 1 : 0, 0.22);
            double p = Animator.approach(press, mouseDown && isEnabled() ? 1 : 0, 0.45);
            boolean moving = h != hover || p != press;
            hover = h;
            press = p;
            repaint();
            if (!moving) animating = false;
            return moving;
        });
    }

    @Override
    public void updateUI() {
        super.updateUI();
        if (fill != null) setFill(fill); // keep the custom look after a theme switch
    }

    @Override
    protected void paintComponent(Graphics g) {
        if (fill == null) {
            super.paintComponent(g);
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        double lift = isEnabled() ? hover * 1.0 - press * 1.5 : 0; // up on hover, down on press
        int pad = 3;

        if (isEnabled()) {
            // soft shadow: a few stacked translucent pills, stronger on hover, flatter when pressed
            double strength = 0.10 + 0.18 * hover - 0.12 * press;
            for (int i = 3; i >= 1; i--) {
                float a = (float) Math.max(0, strength / i);
                g2.setColor(new Color(0, 0, 0, Math.min(255, (int) (a * 255))));
                g2.fill(new RoundRectangle2D.Double(pad - i * 0.5, pad + 1.5 + i - lift, w - 2 * pad + i, h - 2 * pad, ARC + i, ARC + i));
            }
        }

        Color base = isEnabled() ? fill : disabledFill();
        Color c = isEnabled() ? mix(base, Color.BLACK, 0.10 * hover + 0.10 * press) : base;
        RoundRectangle2D shape = new RoundRectangle2D.Double(pad, pad - lift, w - 2 * pad, h - 2 * pad, ARC, ARC);
        // gentle top-to-bottom gradient gives the pill some depth
        g2.setPaint(new GradientPaint(0, (float) (pad - lift), mix(c, Color.WHITE, isEnabled() ? 0.10 : 0),
                0, (float) (h - pad - lift), c));
        g2.fill(shape);
        if (isEnabled() && isFocusOwner()) {
            g2.setColor(new Color(255, 255, 255, 140));
            g2.setStroke(new BasicStroke(1.5f));
            g2.draw(new RoundRectangle2D.Double(pad + 2, pad + 2 - lift, w - 2 * pad - 4, h - 2 * pad - 4, ARC - 3, ARC - 3));
        }
        g2.dispose();

        // text on top, moved with the pill (drawn here: changing the foreground inside paint would loop)
        Graphics2D gt = (Graphics2D) g.create();
        gt.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        gt.setFont(getFont());
        gt.setColor(isEnabled() ? Color.WHITE : disabledText());
        FontMetrics fm = gt.getFontMetrics();
        String text = getText() == null ? "" : getText();
        int tx = (w - fm.stringWidth(text)) / 2;
        int ty = (int) Math.round((h - fm.getHeight()) / 2.0 + fm.getAscent() - lift);
        gt.drawString(text, tx, ty);
        gt.dispose();
    }

    private static Color disabledFill() {
        Color c = UIManager.getColor("App.filledDisabledBackground");
        return c != null ? c : new Color(0xE5E7EB);
    }

    private static Color disabledText() {
        Color c = UIManager.getColor("App.filledDisabledText");
        return c != null ? c : new Color(0x9CA3AF);
    }

    static Color mix(Color a, Color b, double t) {
        t = Math.max(0, Math.min(1, t));
        return new Color(
                (int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }
}
