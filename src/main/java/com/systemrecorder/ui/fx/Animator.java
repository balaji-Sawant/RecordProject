package com.systemrecorder.ui.fx;

import javax.swing.*;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;

/**
 * One shared ~60 fps Swing timer for every effect in the app. It runs only while some
 * animation is active and stops by itself when all are done, so an idle window costs
 * no CPU. Everything runs on the Swing thread.
 */
public final class Animator {

    /** A running animation; {@link #cancel()} stops it without calling its end action. */
    public interface Handle {
        void cancel();
    }

    private static final List<BooleanSupplier> active = new ArrayList<>();
    private static final Timer timer = new Timer(16, e -> tick());

    private Animator() {
    }

    /**
     * Calls {@code frame} with an eased 0→1 value for {@code ms} milliseconds, then
     * {@code done} (may be null).
     */
    public static Handle tween(int ms, DoubleConsumer frame, Runnable done) {
        long start = System.nanoTime();
        boolean[] cancelled = {false};
        frame.accept(0);
        loop(() -> {
            if (cancelled[0]) return false;
            double t = Math.min(1, (System.nanoTime() - start) / 1e6 / ms);
            frame.accept(easeOutCubic(t));
            if (t >= 1) {
                if (done != null) done.run();
                return false;
            }
            return true;
        });
        return () -> cancelled[0] = true;
    }

    /** Calls {@code tick} every frame until it returns false. */
    public static void loop(BooleanSupplier tick) {
        active.add(tick);
        if (!timer.isRunning()) timer.start();
    }

    private static void tick() {
        // copy: a tick may start new animations
        for (BooleanSupplier a : new ArrayList<>(active)) {
            boolean keep;
            try {
                keep = a.getAsBoolean();
            } catch (RuntimeException e) {
                keep = false;
            }
            if (!keep) active.remove(a);
        }
        if (active.isEmpty()) timer.stop();
    }

    public static double easeOutCubic(double t) {
        double u = 1 - t;
        return 1 - u * u * u;
    }

    /** Moves {@code current} toward {@code target} by a fraction suited to ~60 fps. */
    public static double approach(double current, double target, double speed) {
        double next = current + (target - current) * speed;
        return Math.abs(target - next) < 0.002 ? target : next;
    }
}
