package com.three.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.Choreographer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Native Matrix rain (test switch in Dev). The SAME algorithm as the page's canvas rain (index.html "matrix rain"),
 * drawn with the GPU on its own surface behind a transparent WebView, so a rain frame no longer costs a WebView frame.
 * Two layers kept in GPU textures between frames (back: 0.6 res, opaque, upscaled + 55% opacity; front: full res,
 * transparent), both mirrored, same constants, fade formula, glyphs, fps cap (60 Hz vsync with the 24/30/20/18 cap),
 * fall rate and accent colour. Pixel-identical is NOT guaranteed (Android vs Chrome text rasterizing): the owner
 * judges it side by side; the canvas rain stays the default and the fallback.
 */
final class Rain extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Fps { void report(int fps); }

    private static final String GL_CHARS = "\uff66\uff71\uff72\uff73\uff74\uff75\uff76\uff77\uff78\uff79\uff7a\uff7b\uff7c\uff7d\uff7e\uff7f\uff80\uff81\uff82\uff83\uff84\uff85\uff86\uff87\uff88\uff89\uff8a\uff8b\uff8c\uff8d\uff8e\uff8f\uff90\uff91\uff92\uff93\uff94\uff95\uff96\uff97\uff98\uff99\uff9a\uff9b\uff9c\uff9d012345789Z:.=*+-<>|";   // = the page's GL glyph string
    private static final int BG = 0xFF0A0A0C;                 // page --bg, under the rain

    // settings (written from the UI thread, read on the GL thread)
    private volatile float step = 1000f / 24, k = 1, s = 1;
    private volatile int accent = 0xFFFF6A1A;
    private volatile boolean running, showFps;
    private volatile Fps fpsOut;

    // vsync pacing on its own thread (keeps the page's 60 Hz-callback + fps-cap behaviour without touching the UI thread)
    private final HandlerThread vt = new HandlerThread("rain-vsync");
    private Handler vh;
    private Choreographer chor;
    private double last;                                        // ms, same accumulator as the page's loop()
    private int pending;                                        // rain steps waiting for the GL thread
    private final Object lock = new Object();
    private int frames; private long fpsT;

    Rain(Context c) {
        super(c);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 0, 0);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
        vt.start();
        vh = new Handler(vt.getLooper());
        vh.post(new Runnable() { public void run() { chor = Choreographer.getInstance(); } });
    }

    // ---------------- control (UI thread) ----------------
    void startRain() {
        if (running) return;
        running = true;
        vh.post(new Runnable() { public void run() { last = 0; frames = 0; fpsT = 0; if (chor != null) chor.postFrameCallback(tick); } });
    }
    void stopRain() {
        running = false;
        vh.post(new Runnable() { public void run() { if (chor != null) chor.removeFrameCallback(tick); } });
    }
    boolean isRaining() { return running; }
    void setColor(String c) { try { accent = Color.parseColor(c); } catch (Exception ignored) {} }
    void setRate(int f) { if (f <= 0) return; step = 1000f / f; k = 24f / f; vh.post(new Runnable() { public void run() { last = 0; frames = 0; } }); }
    void setSpeed(float v) { s = v; }
    void setFps(boolean on, Fps out) { showFps = on; fpsOut = out; frames = 0; fpsT = 0; }
    void quit() { stopRain(); vt.quitSafely(); }

    private final Choreographer.FrameCallback tick = new Choreographer.FrameCallback() {
        public void doFrame(long nanos) {
            if (!running) return;
            chor.postFrameCallback(this);                       // keep the 60 Hz chain, like requestAnimationFrame
            double t = nanos / 1e6;
            if (last == 0) { last = t; fpsT = (long) t; }
            if (t - last < step - 3) return;                    // fps cap (30/24/20/18)
            last += step; if (t - last > step * 3) last = t;     // don't burst after a stall
            synchronized (lock) { if (pending < 3) pending++; }
            requestRender();
            if (showFps) {
                frames++;
                if (t - fpsT >= 1000) { final int f = (int) Math.round(frames * 1000 / (t - fpsT)); frames = 0; fpsT = (long) t; Fps o = fpsOut; if (o != null) o.report(f); }
            }
        }
    };

    // ---------------- GL ----------------
    private int progSolid, progGlyph, progTex, vbo;
    private int sw, sh;
    private Layer back, front;
    private float[] col = new float[4];

    private final class Layer {
        final float scale, cell, vMin, vMax, fade, gap; final boolean opaque; final int flicker;
        int w, h, cs, rows, fbo, tex, atlas, aw, ah, perRow, atlasW, atlasH, padTop;
        float[] y, v; int[] lastRow, g;
        float fdKey = -1, fd;
        Layer(float scale, float cell, float vMin, float vMax, float fade, float gap, boolean opaque, int flicker) {
            this.scale = scale; this.cell = cell; this.vMin = vMin; this.vMax = vMax; this.fade = fade; this.gap = gap; this.opaque = opaque; this.flicker = flicker;
        }
        float rnd(float a, float b) { return a + (float) Math.random() * (b - a); }
        int glyph() { return (int) (Math.random() * GL_CHARS.length()); }
        void drop(int i, boolean first) {
            y[i] = first ? -rnd(0, rows * 1.3f) : -rnd(1, rows * gap);
            v[i] = rnd(vMin, vMax); lastRow[i] = -99; g[i] = -1;
        }
        void resize(int W, int H) {
            w = Math.round(W * scale); h = Math.round(H * scale);
            cs = Math.max(6, Math.round(cell * scale)); rows = (int) Math.ceil(h / (float) cs);
            int n = (int) Math.ceil(w / (float) cs);
            y = new float[n]; v = new float[n]; lastRow = new int[n]; g = new int[n];
            for (int i = 0; i < n; i++) drop(i, true);
            buildAtlas(); buildTarget();
        }
        /** White glyphs on an alpha atlas, drawn exactly like canvas fillText(center, textBaseline 'top') at the same sub-pixel phase. */
        void buildAtlas() {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTypeface(Typeface.MONOSPACE); p.setTextSize(cs); p.setTextAlign(Paint.Align.CENTER);
            p.setSubpixelText(true); p.setColor(Color.WHITE);
            Paint.FontMetrics fm = p.getFontMetrics();
            aw = cs * 3; padTop = cs; ah = cs * 3;                // room for ink spilling outside the cell
            perRow = 16; int nr = (GL_CHARS.length() + perRow - 1) / perRow;
            atlasW = perRow * aw; atlasH = nr * ah;
            Bitmap b = Bitmap.createBitmap(atlasW, atlasH, Bitmap.Config.ALPHA_8);
            Canvas c = new Canvas(b);
            for (int i = 0; i < GL_CHARS.length(); i++) {
                float cx = (i % perRow) * aw + cs + cs / 2f;     // cell left = cs inside the slot; centre at +cs/2 (same .5 phase as the page)
                float top = (i / perRow) * ah + padTop;
                c.drawText(GL_CHARS, i, i + 1, cx, top - fm.ascent, p);   // textBaseline 'top' ~ baseline at top + ascent
            }
            int[] t = new int[1]; GLES20.glGenTextures(1, t, 0); atlas = t[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlas);
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
            params(GLES20.GL_NEAREST);
            b.recycle();
        }
        void buildTarget() {
            int[] t = new int[1]; GLES20.glGenTextures(1, t, 0); tex = t[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            params(opaque ? GLES20.GL_LINEAR : GLES20.GL_NEAREST);   // back layer is upscaled with filtering, like the compositor
            GLES20.glGenFramebuffers(1, t, 0); fbo = t[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0);
            if (opaque) GLES20.glClearColor(10 / 255f, 10 / 255f, 12 / 255f, 1); else GLES20.glClearColor(0, 0, 0, 0);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        }
        void clearCell(int i, int row) {
            GLES20.glScissor(i * cs, h - (row + 1) * cs, cs, cs);   // GL scissor origin is bottom-left
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST);
            if (opaque) GLES20.glClearColor(10 / 255f, 10 / 255f, 12 / 255f, 1); else GLES20.glClearColor(0, 0, 0, 0);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);
        }
        void text(int gi, int i, int row, int argb) {
            GLES20.glUseProgram(progGlyph);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlas);
            float sx = (gi % perRow) * aw, sy = (gi / perRow) * ah;
            rect(progGlyph, i * cs - cs, row * cs - padTop, aw, ah, w, h);
            uv(progGlyph, sx / atlasW, sy / atlasH, aw / (float) atlasW, ah / (float) atlasH);
            color(progGlyph, argb, 1);
            draw(progGlyph);
        }
        void step(int accentArgb, float ks) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
            GLES20.glViewport(0, 0, w, h);
            // fade the whole layer a little each frame -> trails (same formula as the page, keyed on K*S)
            if (ks != fdKey) { fdKey = ks; fd = Float.parseFloat(String.format(java.util.Locale.US, "%.4f", 1 - Math.pow(1 - fade, ks))); }
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glUseProgram(progSolid);
            rect(progSolid, 0, 0, w, h, w, h);
            if (opaque) { GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); colorPremul(progSolid, 10 / 255f, 10 / 255f, 12 / 255f, fd); }
            else { GLES20.glBlendFunc(GLES20.GL_ZERO, GLES20.GL_ONE_MINUS_SRC_ALPHA); colorPremul(progSolid, 0, 0, 0, fd); }   // destination-out
            draw(progSolid);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);              // premultiplied source-over for text
            for (int i = 0; i < y.length; i++) {
                y[i] += v[i] * k * s; int r = (int) Math.floor(y[i]);
                if (r == lastRow[i]) continue;
                int lr = lastRow[i];
                if (lr >= 0 && lr < rows) { clearCell(i, lr); text(g[i], i, lr, accentArgb); }   // previous head -> accent trail
                for (int q = Math.max(lr + 1, 0); q < r && q < rows; q++) { clearCell(i, q); text(glyph(), i, q, accentArgb); }   // fill skipped rows
                if (r >= 0 && r < rows) { g[i] = glyph(); text(g[i], i, r, 0xFFFFF6EC); }            // new white head
                lastRow[i] = r;
                if (r >= rows) drop(i, false);
            }
            for (int f = 0; f < flicker; f++) {                                                    // a couple of glyphs flicker in trails
                int j = (int) (Math.random() * y.length), rr = lastRow[j] - 1 - (int) (Math.random() * 8);
                if (rr >= 0 && rr < rows) { clearCell(j, rr); text(glyph(), j, rr, accentArgb); }
            }
        }
    }

    private static void params(int filter) {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
    }

    private static final String VS =
        "attribute vec2 a; uniform vec4 uRect; uniform vec4 uUv; uniform vec2 uSize; varying vec2 vUv;\n" +
        "void main(){ vec2 p = uRect.xy + a * uRect.zw; gl_Position = vec4(p.x / uSize.x * 2.0 - 1.0, 1.0 - p.y / uSize.y * 2.0, 0.0, 1.0); vUv = uUv.xy + a * uUv.zw; }";
    private static final String FS_SOLID = "precision mediump float; uniform vec4 uCol; void main(){ gl_FragColor = uCol; }";
    private static final String FS_GLYPH = "precision mediump float; uniform sampler2D t; uniform vec4 uCol; varying vec2 vUv;\n" +
        "void main(){ float al = texture2D(t, vUv).a; gl_FragColor = vec4(uCol.rgb * al, al); }";
    private static final String FS_TEX = "precision mediump float; uniform sampler2D t; uniform vec4 uCol; varying vec2 vUv;\n" +
        "void main(){ gl_FragColor = texture2D(t, vUv) * uCol.a; }";

    private static int shader(int type, String src) {
        int sh = GLES20.glCreateShader(type); GLES20.glShaderSource(sh, src); GLES20.glCompileShader(sh); return sh;
    }
    private static int program(String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, VS));
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glBindAttribLocation(p, 0, "a");
        GLES20.glLinkProgram(p); return p;
    }
    private static void rect(int p, float x, float y, float w, float h, float W, float H) {
        GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "uRect"), x, y, w, h);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(p, "uSize"), W, H);
    }
    private static void uv(int p, float u, float v, float du, float dv) { GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "uUv"), u, v, du, dv); }
    private static void color(int p, int argb, float a) {
        GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "uCol"), Color.red(argb) / 255f, Color.green(argb) / 255f, Color.blue(argb) / 255f, a);
    }
    private static void colorPremul(int p, float r, float g, float b, float a) { GLES20.glUniform4f(GLES20.glGetUniformLocation(p, "uCol"), r * a, g * a, b * a, a); }
    private void draw(int p) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig cfg) {
        progSolid = program(FS_SOLID); progGlyph = program(FS_GLYPH); progTex = program(FS_TEX);
        FloatBuffer fb = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(new float[]{0, 0, 1, 0, 0, 1, 1, 1}).position(0);
        int[] b = new int[1]; GLES20.glGenBuffers(1, b, 0); vbo = b[0];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 8 * 4, fb, GLES20.GL_STATIC_DRAW);
        back = null; front = null; sw = 0;
    }

    @Override public void onSurfaceChanged(GL10 unused, int w, int h) {
        if (back != null && w == sw && h == sh) return;
        sw = w; sh = h;
        back = new Layer(.6f, 15, .22f, .5f, .07f, .5f, true, 1);
        front = new Layer(1f, 21, .4f, .95f, .09f, 1.2f, false, 2);
        back.resize(w, h); front.resize(w, h);
    }

    @Override public void onDrawFrame(GL10 unused) {
        if (back == null) return;
        int n; synchronized (lock) { n = pending; pending = 0; }
        int acc = accent; float ks = k * s;
        for (int i = 0; i < n; i++) { back.step(acc, ks); front.step(acc, ks); }
        // composite: page background, back layer (upscaled, 55%), front layer; both mirrored like the CSS scaleX(-1)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, sw, sh);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glClearColor(Color.red(BG) / 255f, Color.green(BG) / 255f, Color.blue(BG) / 255f, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(progTex);
        rect(progTex, 0, 0, sw, sh, sw, sh);
        uv(progTex, 1, 1, -1, -1);                                // mirrored; FBO texture rows are bottom-up
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, back.tex); color(progTex, 0xFFFFFFFF, .55f); draw(progTex);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, front.tex); color(progTex, 0xFFFFFFFF, 1f); draw(progTex);
    }
}
