import android.media.audiofx.Visualizer;

/** Runs ON THE RADIO (app_process, read-only): can the output-mix visualizer see the music, and can we find a beat?
 *  Usage: CLASSPATH=/data/local/tmp/vizprobe.dex app_process / VizProbe [seconds]
 *  Prints per-second bass level and the beat (onset) times it would nod to. Releases the visualizer at the end. */
public class VizProbe {
    public static void main(String[] a) throws Exception {
        int secs = a.length > 0 ? Integer.parseInt(a[0]) : 10;
        Visualizer v;
        try { v = new Visualizer(0); }
        catch (Throwable t) { System.out.println("VISUALIZER FAIL: " + t); return; }
        try {
            int[] range = Visualizer.getCaptureSizeRange();
            v.setEnabled(false);
            v.setCaptureSize(256);
            v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            v.setEnabled(true);
            System.out.println("visualizer ok, capture range " + range[0] + "-" + range[1] + ", rate " + Visualizer.getMaxCaptureRate() / 1000 + " Hz max");
            byte[] fft = new byte[256];
            double avg = 0; long lastOnset = 0; int onsets = 0; long sumGap = 0; int gaps = 0;
            long t0 = System.currentTimeMillis(), nextPrint = t0 + 1000; double secMax = 0; int nonzero = 0, samples = 0;
            while (System.currentTimeMillis() - t0 < secs * 1000L) {
                v.getFft(fft);
                double bass = 0;                       // bins 1..6 ~ 0-260 Hz at 44.1 kHz / 256
                for (int k = 1; k <= 6; k++) { double re = fft[2 * k], im = fft[2 * k + 1]; bass += Math.sqrt(re * re + im * im); }
                samples++; if (bass > 0) nonzero++;
                long now = System.currentTimeMillis();
                if (avg > 2 && bass > avg * 1.6 && now - lastOnset > 280) {
                    if (lastOnset > 0) { long g = now - lastOnset; if (g < 1500) { sumGap += g; gaps++; } }
                    lastOnset = now; onsets++;
                }
                avg = avg * 0.9 + bass * 0.1;
                secMax = Math.max(secMax, bass);
                if (now >= nextPrint) { System.out.println(String.format("t=%2ds bassMax=%5.1f avg=%5.1f onsets=%d", (now - t0) / 1000, secMax, avg, onsets)); secMax = 0; nextPrint += 1000; }
                Thread.sleep(50);
            }
            System.out.println("samples " + samples + ", with sound " + nonzero);
            if (gaps > 0) { double g = sumGap / (double) gaps; double bpm = 60000 / g; System.out.println(String.format("beat gap %.0f ms = %.0f bpm (half-time nod if > 130: %.0f)", g, bpm, bpm > 130 ? bpm / 2 : bpm)); }
            else System.out.println("no steady beat found");
        } finally {
            v.setEnabled(false); v.release();
        }
    }
}
