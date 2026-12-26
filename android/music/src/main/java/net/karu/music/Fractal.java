package net.karu.music;

import android.content.Context;
import android.graphics.Color;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * A fractal that moves with the music: drawn on the GPU (one fragment shader, several kinds), at half the screen's
 * resolution, coloured from the cover. Bass zooms and pushes, the middle bends the shape, the treble adds sparkle.
 */
final class Fractal extends GLSurfaceView implements GLSurfaceView.Renderer {
    static final String[] KINDS = {"Bloom", "Nebula", "Kaleidoscope", "Waves"};
    static final String[] KIND_INFO = {"A Julia set that blooms with the bass", "Folding space, like gas clouds",
            "Mirrors turning with the beat", "Soft lines of colour, calmest of all"};

    private int prog, uRes, uT, uBass, uMid, uHigh, uLvl, uMode, uC1, uC2;
    private int w, h;
    private final FloatBuffer quad;
    private final long t0 = SystemClock.uptimeMillis();
    volatile int kind = 0;
    volatile float intensity = 1f;
    private final float[] c1 = {1f, 0.83f, 0.29f}, c2 = {0.2f, 0.1f, 0.4f}, t1 = c1.clone(), t2 = c2.clone();
    private float sb, sm, sh, sl;

    Fractal(Context c) {
        super(c);
        setEGLContextClientVersion(2);
        setRenderer(this);
        setRenderMode(RENDERMODE_CONTINUOUSLY);
        float[] v = {-1, -1, 1, -1, -1, 1, 1, 1};
        quad = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(v).position(0);
    }

    void colors(int accent, int deep) {
        t1[0] = Color.red(accent) / 255f; t1[1] = Color.green(accent) / 255f; t1[2] = Color.blue(accent) / 255f;
        t2[0] = Color.red(deep) / 255f; t2[1] = Color.green(deep) / 255f; t2[2] = Color.blue(deep) / 255f;
    }

    @Override protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        if (nw > 0 && nh > 0) getHolder().setFixedSize(Math.max(1, nw / 2), Math.max(1, nh / 2));
    }

    private static final String VS = "attribute vec2 p; void main(){ gl_Position = vec4(p, 0.0, 1.0); }";
    private static final String FS =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n" +
            "uniform vec2 res; uniform float t, bass, mid, high, lvl; uniform int mode; uniform vec3 c1, c2;\n" +
            "vec3 pal(float x){ return mix(c2, c1, 0.5 + 0.5*sin(6.2831*x)) + 0.18*cos(6.2831*(x + vec3(0.0, 0.33, 0.67))); }\n" +
            "mat2 rot(float a){ float c = cos(a), s = sin(a); return mat2(c, -s, s, c); }\n" +
            "void main(){\n" +
            "  vec2 uv = (gl_FragCoord.xy*2.0 - res) / min(res.x, res.y);\n" +
            "  vec3 col = vec3(0.0);\n" +
            "  if (mode == 0) {\n" +
            "    vec2 z = rot(t*0.05) * uv * (1.15 - 0.22*bass);\n" +
            "    vec2 c = vec2(-0.8 + 0.035*sin(t*0.09) + 0.02*mid, 0.156 + 0.035*cos(t*0.11) + 0.02*bass);\n" +
            "    float n = 0.0, m = 0.0, trap = 10.0;\n" +
            "    for (int i = 0; i < 64; i++) { z = vec2(z.x*z.x - z.y*z.y, 2.0*z.x*z.y) + c; m = dot(z, z); trap = min(trap, abs(z.x*z.y)); if (m > 64.0) break; n += 1.0; }\n" +
            "    float f = (n - log2(log2(max(m, 1.0001))) + 4.0) / 64.0;\n" +
            "    col = n >= 63.0 ? pal(trap*3.0 + t*0.03) * (0.12 + 0.25*exp(-trap*12.0)) * (1.0 + bass)\n" +
            "                    : pal(f*2.2 + t*0.025) * pow(f, 0.6) * (0.9 + 0.6*bass);\n" +

            "  } else if (mode == 1) {\n" +
            "    vec2 q = rot(t*0.03) * uv * (0.55 + 0.08*sin(t*0.07) - 0.08*bass);\n" +
            "    float acc = 0.0, k = 0.78 + 0.1*sin(t*0.05) + 0.06*mid;\n" +
            "    for (int i = 0; i < 16; i++) { q = abs(q) / dot(q, q) - vec2(k, 0.62 + 0.05*bass); acc += exp(-5.0*abs(length(q) - 0.6 - 0.1*high)); }\n" +
            "    col = pal(acc*0.06 + t*0.015) * acc * (0.06 + 0.05*bass);\n" +
            "  } else if (mode == 2) {\n" +
            "    float r = length(uv), a = atan(uv.y, uv.x) + t*0.08 + 0.3*bass;\n" +
            "    float seg = 6.2831 / 8.0; a = mod(a, seg); a = abs(a - seg*0.5);\n" +
            "    vec2 p = vec2(cos(a), sin(a)) * r * (1.6 - 0.3*bass);\n" +
            "    float acc = 0.0;\n" +
            "    for (int i = 0; i < 7; i++) { p = abs(p) - 0.5 - 0.08*mid; p = rot(0.6 + t*0.04) * p * 1.35; acc += exp(-12.0*abs(p.y)) + 0.4*exp(-20.0*abs(p.x)); }\n" +
            "    col = pal(acc*0.12 + r*0.4 - t*0.04) * acc * (0.18 + 0.12*high) * (1.0 + 0.6*bass);\n" +
            "  } else {\n" +
            "    float acc = 0.0;\n" +
            "    for (int i = 0; i < 6; i++) { float fi = float(i);\n" +
            "      float y = uv.y + 0.25*sin(uv.x*(1.5 + fi*0.4) + t*(0.3 + fi*0.05) + fi) * (0.6 + 0.6*mid) + (fi - 2.5)*0.18;\n" +
            "      acc += (0.004 + 0.01*bass) / abs(y) ; }\n" +
            "    col = pal(uv.x*0.15 + t*0.02) * min(acc, 3.0) * 0.6 + c2*0.2;\n" +
            "  }\n" +
            "  col *= 0.75 + 0.5*lvl;\n" +
            "  col += c1 * 0.04 * high;\n" +
            "  col *= 1.0 - 0.35*dot(uv*0.5, uv*0.5);\n" +
            "  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);\n" +
            "}\n";

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src); GLES20.glCompileShader(s);
        int[] ok = new int[1]; GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) android.util.Log.e("KaruFractal", GLES20.glGetShaderInfoLog(s));
        return s;
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig cfg) {
        prog = GLES20.glCreateProgram();
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, VS));
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, FS));
        GLES20.glBindAttribLocation(prog, 0, "p");
        GLES20.glLinkProgram(prog);
        uRes = GLES20.glGetUniformLocation(prog, "res"); uT = GLES20.glGetUniformLocation(prog, "t");
        uBass = GLES20.glGetUniformLocation(prog, "bass"); uMid = GLES20.glGetUniformLocation(prog, "mid"); uHigh = GLES20.glGetUniformLocation(prog, "high");
        uLvl = GLES20.glGetUniformLocation(prog, "lvl"); uMode = GLES20.glGetUniformLocation(prog, "mode");
        uC1 = GLES20.glGetUniformLocation(prog, "c1"); uC2 = GLES20.glGetUniformLocation(prog, "c2");
    }

    @Override public void onSurfaceChanged(GL10 gl, int width, int height) { w = width; h = height; GLES20.glViewport(0, 0, w, h); }

    private float time;
    private long last = SystemClock.uptimeMillis();

    @Override public void onDrawFrame(GL10 gl) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - last) / 1000f); last = now;
        Sound.breathe(now - t0, Player.playing);
        float k = intensity;
        sb += (Sound.bass * k - sb) * 0.35f; sm += (Sound.mid * k - sm) * 0.2f; sh += (Sound.high * k - sh) * 0.25f; sl += (Sound.level * k - sl) * 0.15f;
        time += dt * (0.6f + 0.9f * sl);                // the music speeds it up a little
        for (int i = 0; i < 3; i++) { c1[i] += (t1[i] - c1[i]) * 0.03f; c2[i] += (t2[i] - c2[i]) * 0.03f; }
        GLES20.glUseProgram(prog);
        GLES20.glUniform2f(uRes, w, h); GLES20.glUniform1f(uT, time);
        GLES20.glUniform1f(uBass, sb); GLES20.glUniform1f(uMid, sm); GLES20.glUniform1f(uHigh, sh); GLES20.glUniform1f(uLvl, sl);
        GLES20.glUniform1i(uMode, kind);
        GLES20.glUniform3f(uC1, c1[0], c1[1], c1[2]); GLES20.glUniform3f(uC2, c2[0], c2[1], c2[2]);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }
}
