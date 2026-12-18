package com.three.launcher;

import android.media.audiofx.Visualizer;

/**
 * DJ cat beat finder. Reads the bass level of what the radio is playing (Android's output-mix visualizer:
 * levels only, nothing is recorded or saved), ~20 times a second on its own thread, and works out the beat.
 * Runs only while the page asks (DJ cat on screen + music playing). Needs RECORD_AUDIO (Android's rule for visualizers).
 * Tested on the radio 12-18: Android Auto via HUR, 141 bpm found in 10 s.
 */
final class Beat {
    private static Visualizer viz;
    private static Thread th;
    private static volatile boolean run;
    private static volatile long lastOnset, period;          // ms (wall clock, same as JS Date.now())
    private static volatile int lastStrong;                   // 2 = a hit clearly louder than the recent ones (kick/drop)
    private static final long[] gaps = new long[8];
    private static int ng, gi;

    static synchronized boolean start() {
        if (run) return true;
        try {
            viz = new Visualizer(0);
            viz.setEnabled(false);
            viz.setCaptureSize(256);
            viz.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            viz.setEnabled(true);
        } catch (Throwable t) { release(); return false; }
        run = true; ng = 0; gi = 0; period = 0; lastOnset = 0; lastStrong = 1;
        th = new Thread(new Runnable() { public void run() { loop(); } }, "djcat-beat");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
        return true;
    }

    static synchronized void stop() { run = false; release(); }

    private static void release() {
        Visualizer v = viz; viz = null;
        if (v != null) try { v.setEnabled(false); v.release(); } catch (Throwable t) { }
    }

    /** "period,lastOnset,strength" (ms, ms, 1|2); period 0 = no steady beat yet. "off" = not running (e.g. stopped when Hub Home went behind). */
    static String state() { return run ? period + "," + lastOnset + "," + lastStrong : "off"; }

    private static void loop() {
        byte[] fft = new byte[256];
        double avg = 0, hitAvg = 0; long prev = 0;
        while (run) {
            Visualizer v = viz;
            if (v == null) break;
            try { v.getFft(fft); } catch (Throwable t) { break; }
            double bass = 0;                                   // bins 1..6 ~ 0-260 Hz
            for (int k = 1; k <= 6; k++) { double re = fft[2 * k], im = fft[2 * k + 1]; bass += Math.sqrt(re * re + im * im); }
            long now = System.currentTimeMillis();
            if (avg > 2 && bass > avg * 1.6 && now - prev > 280) {
                if (prev > 0) {
                    long g = now - prev;
                    if (g >= 300 && g <= 1500) { gaps[gi] = g; gi = (gi + 1) % gaps.length; if (ng < gaps.length) ng++; period = median(); }
                }
                lastStrong = (hitAvg > 0 && bass > hitAvg * 1.25) ? 2 : 1;
                hitAvg = hitAvg == 0 ? bass : hitAvg * 0.8 + bass * 0.2;
                prev = now; lastOnset = now;
            }
            avg = avg * 0.9 + bass * 0.1;
            try { Thread.sleep(50); } catch (InterruptedException e) { break; }
        }
    }

    private static long median() {
        if (ng < 3) return 0;
        long[] s = new long[ng];
        System.arraycopy(gaps, 0, s, 0, ng);
        java.util.Arrays.sort(s);
        return s[ng / 2];
    }
}
