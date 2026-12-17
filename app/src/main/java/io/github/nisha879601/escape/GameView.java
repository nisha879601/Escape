package io.github.nisha879601.escape;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Random;

/**
 * The whole game: a little light-ship called Wisp flies out through seven layers of space,
 * past the edge of the universe and into what lies beyond.
 *
 * Everything is simulated in "world units": the screen is always 1000 units wide and as tall
 * as its aspect ratio needs, so the game plays the same on every phone.
 */
public final class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {

    private static final int TITLE = 0, PLAYING = 1, PAUSED = 2, OVER = 3;
    private static final float W = 1000f;
    private static final float PLAYER_HIT = 15f;
    private static final float DASH_TIME = 0.9f, DASH_COOLDOWN = 5f;

    // ---- threading -------------------------------------------------------------------------
    private final Object lock = new Object();
    private final SurfaceHolder holder;
    private Thread thread;
    private volatile boolean running;
    private boolean surfaceReady, resumed;

    private final Random rnd = new Random();
    private final SharedPreferences prefs;
    private final Vibrator vibrator;

    // ---- screen ----------------------------------------------------------------------------
    private float u = 1f;     // pixels per world unit
    private float H = 2000f;  // world height
    private boolean worldReady;

    // ---- state -----------------------------------------------------------------------------
    private int state = TITLE;
    private float time, stateTime;

    // player
    private float px, py, bx, by, driftX, driftY;
    private float anchorShipX, anchorShipY, anchorFingerX, anchorFingerY;
    private boolean touching;
    private int shields;
    private float invuln, dashTime, dashCooldown;
    private float shake, flash;
    private int flashColor = Color.WHITE;
    private float bank;

    // taps
    private long downAt, lastTapAt;
    private float downX, downY;
    private boolean moved;
    private int steerPointer;

    // run progress
    private float distance, speed;
    private int dust, bonus;
    private int layerIdx, shownLayer = -1;
    private float bannerTime = 99f;
    private boolean escaped;
    private float spawnTimer, dustTimer, coreTimer;
    private int reachedLayer;

    // saved
    private int best, escapes, lastScore;
    private boolean newBest;

    // lerped colours
    private int curTop, curBottom, curAccent;
    private float starLight = 1f;

    // ---- entities --------------------------------------------------------------------------
    private static final class Ob {
        int type;
        float x, y, vx, vy, r, rot, vr, t, baseX, warn, gapX, gapW, gapV;
        float[] shape;
    }

    private static final class Pick {
        boolean core;
        float x, y, t;
    }

    private final ArrayList<Ob> obs = new ArrayList<>();
    private final ArrayList<Pick> picks = new ArrayList<>();

    private static final int PMAX = 900;
    private final float[] ppx = new float[PMAX], ppy = new float[PMAX], pvx = new float[PMAX],
            pvy = new float[PMAX], plife = new float[PMAX], pmax = new float[PMAX], psize = new float[PMAX];
    private final int[] pcol = new int[PMAX];
    private int pnext;

    private static final int STARS = 170;
    private final float[] sx = new float[STARS], sy = new float[STARS], sz = new float[STARS];
    private static final int BLOBS = 6;
    private final float[] blx = new float[BLOBS], bly = new float[BLOBS], blr = new float[BLOBS];

    // ---- drawing helpers -------------------------------------------------------------------
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shipPath = new Path();
    private final Path tmpPath = new Path();
    private final RectF rect = new RectF();
    private final HashMap<Integer, Shader> glowCache = new HashMap<>();
    private Shader bgShader;
    private int bgShaderTop, bgShaderBottom;
    private float bgShaderH;
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);

    public GameView(Context ctx) {
        super(ctx);
        holder = getHolder();
        holder.addCallback(this);
        setFocusable(true);
        setKeepScreenOn(true);
        prefs = ctx.getSharedPreferences("escape", Context.MODE_PRIVATE);
        best = prefs.getInt("best", 0);
        escapes = prefs.getInt("escapes", 0);
        vibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);

        Layer l = Layer.ALL[0];
        curTop = l.top;
        curBottom = l.bottom;
        curAccent = l.accent;

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        text.setTextAlign(Paint.Align.CENTER);

        shipPath.moveTo(0f, -32f);
        shipPath.lineTo(9f, -8f);
        shipPath.lineTo(24f, 20f);
        shipPath.lineTo(8f, 13f);
        shipPath.lineTo(0f, 22f);
        shipPath.lineTo(-8f, 13f);
        shipPath.lineTo(-24f, 20f);
        shipPath.lineTo(-9f, -8f);
        shipPath.close();
    }

    // =========================================================================================
    // Lifecycle
    // =========================================================================================

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        surfaceReady = true;
        startThread();
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int width, int height) {
        synchronized (lock) {
            if (width <= 0 || height <= 0) return;
            float oldH = H;
            u = width / W;
            H = height / u;
            if (!worldReady) {
                for (int i = 0; i < STARS; i++) {
                    sx[i] = rnd.nextFloat() * W;
                    sy[i] = rnd.nextFloat() * H;
                    sz[i] = rnd.nextFloat();
                }
                for (int i = 0; i < BLOBS; i++) {
                    blx[i] = rnd.nextFloat() * W;
                    bly[i] = rnd.nextFloat() * H;
                    blr[i] = 280f + rnd.nextFloat() * 320f;
                }
                worldReady = true;
            } else if (oldH > 0f && oldH != H) {
                float k = H / oldH;
                for (int i = 0; i < STARS; i++) sy[i] *= k;
                py *= k;
                by *= k;
            }
            bgShader = null;
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        surfaceReady = false;
        stopThread();
    }

    public void onResumeView() {
        resumed = true;
        startThread();
    }

    public void onPauseView() {
        resumed = false;
        synchronized (lock) {
            if (state == PLAYING) setState(PAUSED);
            touching = false;
        }
        stopThread();
    }

    /** @return true when the back press was used by the game. */
    public boolean onBack() {
        synchronized (lock) {
            if (state == PLAYING) {
                setState(PAUSED);
                return true;
            }
            if (state == PAUSED) {
                setState(TITLE);
                obs.clear();
                picks.clear();
                return true;
            }
            if (state == OVER) {
                setState(TITLE);
                return true;
            }
            return false;
        }
    }

    private void startThread() {
        if (running || !surfaceReady || !resumed) return;
        running = true;
        thread = new Thread(this, "escape-loop");
        thread.start();
    }

    private void stopThread() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) {
            try {
                t.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public void run() {
        long last = System.nanoTime();
        while (running) {
            long now = System.nanoTime();
            float dt = Math.min(0.05f, (now - last) / 1e9f);
            last = now;
            synchronized (lock) {
                update(dt);
            }
            Canvas c = null;
            try {
                c = Build.VERSION.SDK_INT >= 26 ? holder.lockHardwareCanvas() : holder.lockCanvas();
                if (c != null) {
                    synchronized (lock) {
                        render(c);
                    }
                }
            } catch (RuntimeException ignored) {
                // surface went away mid-frame; the loop will stop shortly
            } finally {
                if (c != null) {
                    try {
                        holder.unlockCanvasAndPost(c);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            long spent = (System.nanoTime() - now) / 1_000_000L;
            if (spent < 6) {
                try {
                    Thread.sleep(6 - spent);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    // =========================================================================================
    // Input
    // =========================================================================================

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX() / u, y = e.getY() / u;
        long now = SystemClock.uptimeMillis();
        synchronized (lock) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downAt = now;
                    downX = x;
                    downY = y;
                    moved = false;
                    if (state == TITLE) {
                        if (stateTime > 0.35f) startRun();
                        return true;
                    }
                    if (state == OVER) {
                        if (stateTime > 1.0f) startRun();
                        return true;
                    }
                    if (state == PAUSED) setState(PLAYING);
                    touching = true;
                    steerPointer = e.getPointerId(0);
                    anchorFingerX = x;
                    anchorFingerY = y;
                    anchorShipX = bx;
                    anchorShipY = by;
                    if (now - lastTapAt < 300) {
                        dash();
                        lastTapAt = 0;
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (state == PLAYING) dash();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int idx = e.findPointerIndex(steerPointer);
                    if (state == PLAYING && touching && idx >= 0) {
                        float fx = e.getX(idx) / u, fy = e.getY(idx) / u;
                        bx = clamp(anchorShipX + (fx - anchorFingerX) * 1.15f, 26f, W - 26f);
                        by = clamp(anchorShipY + (fy - anchorFingerY) * 1.15f, H * 0.32f, H - 60f);
                        if (Math.abs(fx - downX) + Math.abs(fy - downY) > 18f) moved = true;
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP: {
                    // keep steering smoothly with whichever finger stays down
                    int up = e.getActionIndex();
                    int keep = up == 0 ? 1 : 0;
                    if (e.getPointerId(up) == steerPointer && keep < e.getPointerCount()) {
                        anchorFingerX = e.getX(keep) / u;
                        anchorFingerY = e.getY(keep) / u;
                        anchorShipX = bx;
                        anchorShipY = by;
                        steerPointer = e.getPointerId(keep);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    touching = false;
                    if (!moved && now - downAt < 220) lastTapAt = now;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    touching = false;
                    return true;
                default:
                    return true;
            }
        }
    }

    private void dash() {
        if (state != PLAYING || dashCooldown > 0f) return;
        dashTime = DASH_TIME;
        dashCooldown = DASH_COOLDOWN;
        buzz(25);
        for (int i = 0; i < 40; i++) {
            float a = rnd.nextFloat() * 6.2832f;
            float s = 200f + rnd.nextFloat() * 380f;
            particle(px, py, (float) Math.cos(a) * s, (float) Math.sin(a) * s, 0.5f, 5f, curAccent);
        }
    }

    // =========================================================================================
    // Simulation
    // =========================================================================================

    private void setState(int s) {
        state = s;
        stateTime = 0f;
    }

    private void startRun() {
        obs.clear();
        picks.clear();
        px = bx = W / 2f;
        py = by = H * 0.78f;
        driftX = driftY = 0f;
        shields = 1;
        invuln = 1.5f;
        dashTime = 0f;
        dashCooldown = 0f;
        distance = 0f;
        dust = 0;
        bonus = 0;
        layerIdx = 0;
        shownLayer = -1;
        escaped = false;
        spawnTimer = 1.3f;
        dustTimer = 0.6f;
        coreTimer = 20f;
        speed = Layer.ALL[0].speed;
        newBest = false;
        touching = false;
        lastTapAt = 0;
        setState(PLAYING);
    }

    private void update(float dt) {
        time += dt;
        stateTime += dt;
        flash = Math.max(0f, flash - dt * 1.6f);
        shake *= (float) Math.exp(-dt * 7f);

        float scroll;
        switch (state) {
            case PLAYING:
                scroll = speed * (dashTime > 0f ? 1.6f : 1f);
                break;
            case TITLE:
                scroll = 150f + 50f * (float) Math.sin(time * 0.4f);
                break;
            case OVER:
                scroll = 70f;
                break;
            default:
                scroll = 0f;
        }

        Layer target = state == TITLE ? Layer.ALL[0] : Layer.ALL[layerIdx];
        float k = Math.min(1f, dt * 1.1f);
        curTop = lerpColor(curTop, target.top, k);
        curBottom = lerpColor(curBottom, target.bottom, k);
        curAccent = lerpColor(curAccent, target.accent, k);
        starLight += (target.starLight - starLight) * k;

        if (state == PAUSED) return;

        updateBackground(dt, scroll);
        updateParticles(dt, scroll);

        if (state == PLAYING) {
            updatePlay(dt, scroll);
        } else {
            updateObstacles(dt, scroll, false);
            updatePickups(dt, scroll, false);
            if (state == TITLE) {
                // demo ship on the title screen
                px = W / 2f + (float) Math.sin(time * 0.9f) * 60f;
                py = H * 0.63f + (float) Math.sin(time * 1.7f) * 14f;
                bank = (float) Math.cos(time * 0.9f) * 12f;
                engine(dt);
            }
        }
    }

    private void updateBackground(float dt, float scroll) {
        for (int i = 0; i < STARS; i++) {
            sy[i] += scroll * (0.06f + 0.7f * sz[i]) * dt + 6f * dt;
            if (sy[i] > H + 20f) {
                sy[i] -= H + 40f;
                sx[i] = rnd.nextFloat() * W;
                sz[i] = rnd.nextFloat();
            }
        }
        for (int i = 0; i < BLOBS; i++) {
            bly[i] += (scroll * 0.05f + 4f) * dt;
            if (bly[i] - blr[i] > H) {
                bly[i] = -blr[i] - rnd.nextFloat() * 300f;
                blx[i] = rnd.nextFloat() * W;
                blr[i] = 280f + rnd.nextFloat() * 320f;
            }
        }
    }

    private void updatePlay(float dt, float scroll) {
        // ---- where are we? ------------------------------------------------------------------
        layerIdx = Layer.indexFor(distance);
        reachedLayer = layerIdx;
        if (shownLayer != layerIdx) {
            shownLayer = layerIdx;
            bannerTime = 0f;
            if (layerIdx == Layer.ALL.length - 1 && !escaped) {
                escaped = true;
                flash = 1.2f;
                flashColor = Color.WHITE;
                escapes++;
                prefs.edit().putInt("escapes", escapes).apply();
                buzz(160);
                for (int i = 0; i < 120; i++) {
                    float a = rnd.nextFloat() * 6.2832f;
                    float s = 150f + rnd.nextFloat() * 700f;
                    particle(px, py, (float) Math.cos(a) * s, (float) Math.sin(a) * s, 1.3f, 7f,
                            i % 2 == 0 ? 0xFF5CFFC8 : Color.WHITE);
                }
            } else if (layerIdx > 0) {
                flash = 0.35f;
                flashColor = Layer.ALL[layerIdx].accent;
                buzz(30);
            }
        }
        bannerTime += dt;

        Layer L = Layer.ALL[layerIdx];
        float progress;
        float targetSpeed;
        if (layerIdx < Layer.ALL.length - 1) {
            Layer next = Layer.ALL[layerIdx + 1];
            progress = (distance - L.start) / (next.start - L.start);
            targetSpeed = L.speed + (next.speed - L.speed) * progress;
        } else {
            progress = 1f;
            targetSpeed = Math.min(920f, L.speed + (distance - L.start) * 0.012f);
        }
        speed += (targetSpeed - speed) * Math.min(1f, dt * 0.8f);
        distance += scroll * dt * 0.08f;

        invuln -= dt;
        dashTime -= dt;
        dashCooldown -= dt;

        // ---- gravity from black holes pushes the ship off course ----------------------------
        boolean pulled = false;
        for (int i = 0; i < obs.size(); i++) {
            Ob o = obs.get(i);
            if (o.type != Layer.HOLE) continue;
            float dx = o.x - px, dy = o.y - py;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < 340f && d > 1f) {
                float pull = 15000f / (d + 50f);
                driftX += dx / d * pull * dt;
                driftY += dy / d * pull * dt;
                pulled = true;
                if (rnd.nextFloat() < 0.5f) {
                    float a = rnd.nextFloat() * 6.2832f;
                    float rr = 130f + rnd.nextFloat() * 160f;
                    particle(o.x + (float) Math.cos(a) * rr, o.y + (float) Math.sin(a) * rr,
                            -(float) Math.cos(a) * 160f, -(float) Math.sin(a) * 160f, 0.8f, 3f, 0xFFFFC870);
                }
            }
        }
        if (!pulled) {
            float decay = (float) Math.exp(-dt * 1.6f);
            driftX *= decay;
            driftY *= decay;
        }
        driftX = clamp(driftX, -600f, 600f);
        driftY = clamp(driftY, -600f, 600f);

        float tx = clamp(bx + driftX, 24f, W - 24f);
        float ty = clamp(by + driftY, H * 0.28f, H - 50f);
        float follow = Math.min(1f, dt * 16f);
        float oldX = px;
        px += (tx - px) * follow;
        py += (ty - py) * follow;
        float vxNow = dt > 0f ? (px - oldX) / dt : 0f;
        bank += (clamp(vxNow * 0.025f, -24f, 24f) - bank) * Math.min(1f, dt * 10f);
        engine(dt);

        // ---- spawning ------------------------------------------------------------------------
        spawnTimer -= dt;
        if (spawnTimer <= 0f) {
            float every;
            if (layerIdx < Layer.ALL.length - 1) every = L.spawnEvery * (1f - 0.28f * progress);
            else every = Math.max(0.3f, L.spawnEvery - (distance - L.start) * 0.00003f);
            spawnTimer = every * (0.75f + rnd.nextFloat() * 0.5f);
            spawnHazard(L);
        }
        dustTimer -= dt;
        if (dustTimer <= 0f) {
            dustTimer = 1.3f + rnd.nextFloat() * 1.2f;
            spawnDust();
        }
        coreTimer -= dt;
        if (coreTimer <= 0f) {
            coreTimer = 22f + rnd.nextFloat() * 14f;
            if (shields < 3) {
                Pick p = new Pick();
                p.core = true;
                p.x = 80f + rnd.nextFloat() * (W - 160f);
                p.y = -60f;
                picks.add(p);
            }
        }

        updateObstacles(dt, scroll, true);
        if (state == PLAYING) updatePickups(dt, scroll, true);
    }

    private void engine(float dt) {
        float rad = (float) Math.toRadians(bank);
        float ex = px - (float) Math.sin(rad) * 20f, ey = py + (float) Math.cos(rad) * 20f;
        int n = dashTime > 0f ? 4 : 2;
        for (int i = 0; i < n; i++) {
            particle(ex + rnd.nextFloat() * 10f - 5f, ey,
                    rnd.nextFloat() * 60f - 30f, 260f + rnd.nextFloat() * 160f,
                    0.28f + rnd.nextFloat() * 0.2f, 5f + rnd.nextFloat() * 3f,
                    rnd.nextFloat() < 0.6f ? 0xFF8FF6FF : curAccent);
        }
    }

    private void spawnHazard(Layer L) {
        int total = 0;
        for (int w : L.weights) total += w;
        int roll = rnd.nextInt(Math.max(1, total));
        int type = 0;
        for (int i = 0; i < L.weights.length; i++) {
            roll -= L.weights[i];
            if (roll < 0) {
                type = i;
                break;
            }
        }
        boolean hole = false, rift = false;
        for (int i = 0; i < obs.size(); i++) {
            int t = obs.get(i).type;
            if (t == Layer.HOLE) hole = true;
            if (t == Layer.RIFT) rift = true;
        }
        if (type == Layer.HOLE && (hole || rift)) type = Layer.ASTEROID;
        if (type == Layer.RIFT && (rift || hole)) type = Layer.ASTEROID;

        Ob o = new Ob();
        o.type = type;
        o.t = rnd.nextFloat() * 10f;
        switch (type) {
            case Layer.COMET:
                o.r = 15f;
                o.x = 60f + rnd.nextFloat() * (W - 120f);
                o.y = -50f;
                o.warn = 1.0f;
                break;
            case Layer.MINE:
                o.r = 26f;
                o.baseX = 130f + rnd.nextFloat() * (W - 260f);
                o.x = o.baseX;
                o.y = -50f;
                o.vy = 25f;
                break;
            case Layer.HOLE:
                o.r = 36f;
                o.x = 170f + rnd.nextFloat() * (W - 340f);
                o.y = -220f;
                o.vy = -speed * 0.2f;
                break;
            case Layer.RIFT:
                o.r = 14f;
                o.gapW = Math.max(250f, 340f - Math.max(0f, distance - 12500f) * 0.01f);
                o.gapX = o.gapW / 2f + 50f + rnd.nextFloat() * (W - o.gapW - 100f);
                o.gapV = (rnd.nextBoolean() ? 1f : -1f) * (40f + rnd.nextFloat() * 70f);
                o.y = -40f;
                o.vy = -speed * 0.1f;
                spawnTimer += 0.7f;
                break;
            default:
                o.r = 24f + rnd.nextFloat() * 44f;
                o.x = o.r + rnd.nextFloat() * (W - 2f * o.r);
                o.y = -o.r - 30f;
                o.vy = rnd.nextFloat() * 120f;
                o.vx = rnd.nextFloat() * 100f - 50f;
                o.rot = rnd.nextFloat() * 360f;
                o.vr = rnd.nextFloat() * 90f - 45f;
                int pts = 9;
                o.shape = new float[pts];
                for (int i = 0; i < pts; i++) o.shape[i] = 0.74f + rnd.nextFloat() * 0.34f;
        }
        obs.add(o);
    }

    private void spawnDust() {
        int pattern = rnd.nextInt(3);
        float x0 = 120f + rnd.nextFloat() * (W - 240f);
        int n = 5 + rnd.nextInt(3);
        for (int i = 0; i < n; i++) {
            Pick p = new Pick();
            p.t = i * 0.3f;
            p.y = -40f - i * 58f;
            if (pattern == 0) p.x = x0;
            else if (pattern == 1) p.x = x0 + (float) Math.sin(i * 0.9f) * 90f;
            else p.x = x0 + (i - n / 2f) * 45f;
            p.x = clamp(p.x, 40f, W - 40f);
            picks.add(p);
        }
    }

    private void updateObstacles(float dt, float scroll, boolean collide) {
        for (int i = obs.size() - 1; i >= 0; i--) {
            Ob o = obs.get(i);
            o.t += dt;
            switch (o.type) {
                case Layer.COMET:
                    if (o.warn > 0f) {
                        o.warn -= dt;
                        if (o.warn <= 0f) o.vy = 700f + speed * 0.7f;
                        continue;
                    }
                    o.y += o.vy * dt;
                    for (int k = 0; k < 2; k++) {
                        particle(o.x + rnd.nextFloat() * 12f - 6f, o.y - 8f, rnd.nextFloat() * 40f - 20f,
                                -60f, 0.45f, 6f + rnd.nextFloat() * 4f, k == 0 ? 0xFFFFD27A : 0xFFFF8A3D);
                    }
                    break;
                case Layer.MINE:
                    o.y += (scroll + o.vy) * dt;
                    o.x = o.baseX + (float) Math.sin(o.t * 1.7f) * 95f;
                    break;
                case Layer.RIFT:
                    o.y += (scroll + o.vy) * dt;
                    o.gapX += o.gapV * dt;
                    float half = o.gapW / 2f + 40f;
                    if (o.gapX < half) {
                        o.gapX = half;
                        o.gapV = Math.abs(o.gapV);
                    } else if (o.gapX > W - half) {
                        o.gapX = W - half;
                        o.gapV = -Math.abs(o.gapV);
                    }
                    break;
                default:
                    o.y += (scroll + o.vy) * dt;
                    o.x += o.vx * dt;
                    o.rot += o.vr * dt;
                    if (o.x < o.r || o.x > W - o.r) o.vx = -o.vx;
            }
            float margin = o.type == Layer.HOLE ? 420f : o.r + 60f;
            if (o.y - margin > H) {
                obs.remove(i);
                continue;
            }
            if (collide && state == PLAYING && invuln <= 0f && dashTime <= 0f && hits(o)) {
                if (onHit(o)) obs.remove(i);
                if (state != PLAYING) return;
            }
        }
    }

    private boolean hits(Ob o) {
        if (o.type == Layer.RIFT) {
            if (Math.abs(py - o.y) > o.r + PLAYER_HIT) return false;
            return px - PLAYER_HIT < o.gapX - o.gapW / 2f || px + PLAYER_HIT > o.gapX + o.gapW / 2f;
        }
        float dx = o.x - px, dy = o.y - py;
        float rr = (o.type == Layer.ASTEROID ? o.r * 0.86f : o.r * 0.9f) + PLAYER_HIT;
        return dx * dx + dy * dy < rr * rr;
    }

    /** @return true if the obstacle should be destroyed. */
    private boolean onHit(Ob o) {
        if (shields > 0) {
            shields--;
            invuln = 1.6f;
            shake = 1f;
            flash = 0.5f;
            flashColor = 0xFF6EF0FF;
            buzz(70);
            burst(px, py, 40, 0xFF8FF6FF, 420f);
            if (o.type == Layer.HOLE) {
                float dx = px - o.x, dy = py - o.y;
                float d = Math.max(1f, (float) Math.sqrt(dx * dx + dy * dy));
                driftX += dx / d * 320f;
                driftY += dy / d * 320f;
                return false;
            }
            if (o.type == Layer.RIFT) return false;
            burst(o.x, o.y, 30, o.type == Layer.MINE ? 0xFFFF3D6E : 0xFFB8A8D8, 360f);
            return true;
        }
        die();
        return false;
    }

    private void die() {
        burst(px, py, 70, 0xFF8FF6FF, 520f);
        burst(px, py, 50, curAccent, 320f);
        burst(px, py, 30, Color.WHITE, 650f);
        shake = 1.5f;
        flash = 0.8f;
        flashColor = 0xFFFF3D3D;
        buzz(260);
        lastScore = score();
        if (lastScore > best) {
            best = lastScore;
            newBest = true;
            prefs.edit().putInt("best", best).apply();
        }
        setState(OVER);
    }

    private int score() {
        int extra = escaped ? (int) Math.max(0f, distance - Layer.EDGE) : 0;
        return (int) distance + extra + bonus;
    }

    private void updatePickups(float dt, float scroll, boolean collect) {
        for (int i = picks.size() - 1; i >= 0; i--) {
            Pick p = picks.get(i);
            p.t += dt;
            p.y += scroll * dt;
            if (collect && state == PLAYING) {
                float dx = px - p.x, dy = py - p.y;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d < 150f && d > 0.5f) {
                    float pull = (150f - d) * 9f * dt;
                    p.x += dx / d * pull;
                    p.y += dy / d * pull;
                }
                if (d < PLAYER_HIT + 22f) {
                    picks.remove(i);
                    if (p.core) {
                        shields = Math.min(3, shields + 1);
                        flash = 0.3f;
                        flashColor = 0xFF6EF0FF;
                        burst(p.x, p.y, 30, 0xFF6EF0FF, 300f);
                        buzz(35);
                    } else {
                        dust++;
                        bonus += escaped ? 40 : 20;
                        burst(p.x, p.y, 8, 0xFFFFF3B0, 180f);
                    }
                    continue;
                }
            }
            if (p.y > H + 60f) picks.remove(i);
        }
    }

    private void particle(float x, float y, float vx, float vy, float life, float size, int color) {
        int i = pnext;
        pnext = (pnext + 1) % PMAX;
        ppx[i] = x;
        ppy[i] = y;
        pvx[i] = vx;
        pvy[i] = vy;
        plife[i] = life;
        pmax[i] = life;
        psize[i] = size;
        pcol[i] = color;
    }

    private void burst(float x, float y, int n, int color, float power) {
        for (int i = 0; i < n; i++) {
            float a = rnd.nextFloat() * 6.2832f;
            float s = power * (0.2f + rnd.nextFloat() * 0.8f);
            particle(x, y, (float) Math.cos(a) * s, (float) Math.sin(a) * s,
                    0.5f + rnd.nextFloat() * 0.7f, 4f + rnd.nextFloat() * 5f, color);
        }
    }

    private void updateParticles(float dt, float scroll) {
        float drag = (float) Math.exp(-dt * 1.8f);
        for (int i = 0; i < PMAX; i++) {
            if (plife[i] <= 0f) continue;
            plife[i] -= dt;
            ppx[i] += pvx[i] * dt;
            ppy[i] += (pvy[i] + scroll * 0.35f) * dt;
            pvx[i] *= drag;
            pvy[i] *= drag;
        }
    }

    private void buzz(long ms) {
        if (vibrator == null) return;
        try {
            if (!vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(ms);
            }
        } catch (RuntimeException ignored) {
        }
    }

    // =========================================================================================
    // Rendering
    // =========================================================================================

    private void render(Canvas c) {
        c.save();
        c.scale(u, u);
        if (shake > 0.02f) {
            c.translate((rnd.nextFloat() - 0.5f) * shake * 26f, (rnd.nextFloat() - 0.5f) * shake * 26f);
        }
        drawBackground(c);
        drawPickups(c);
        drawObstacles(c);
        drawParticles(c);
        if (state == PLAYING || state == PAUSED || state == TITLE) drawShip(c);
        c.restore();

        c.save();
        c.scale(u, u);
        if (state == PLAYING || state == PAUSED) drawHud(c);
        if (state == TITLE) drawTitle(c);
        if (state == PAUSED) drawPaused(c);
        if (state == OVER) drawGameOver(c);
        c.restore();

        if (flash > 0f) {
            c.drawColor(withAlpha(flashColor, Math.min(1f, flash) * 0.55f));
        }
    }

    private void drawBackground(Canvas c) {
        if (bgShader == null || bgShaderTop != curTop || bgShaderBottom != curBottom || bgShaderH != H) {
            bgShader = new LinearGradient(0f, 0f, 0f, H, curTop, curBottom, Shader.TileMode.CLAMP);
            bgShaderTop = curTop;
            bgShaderBottom = curBottom;
            bgShaderH = H;
        }
        bgPaint.setShader(bgShader);
        c.drawRect(-40f, -40f, W + 40f, H + 40f, bgPaint);

        for (int i = 0; i < BLOBS; i++) {
            glow(c, blx[i], bly[i], blr[i], withAlpha(curAccent, 0.16f));
        }

        // The Edge: reality glitches in thin bands
        if (layerIdx >= 5 && state != TITLE && rnd.nextFloat() < 0.12f) {
            fill.setColor(withAlpha(curAccent, 0.18f));
            float gy = rnd.nextFloat() * H;
            c.drawRect(0f, gy, W, gy + 3f + rnd.nextFloat() * 10f, fill);
        }

        float scroll = state == PLAYING ? speed * (dashTime > 0f ? 1.6f : 1f) : 150f;
        for (int i = 0; i < STARS; i++) {
            float z = sz[i];
            float a = (0.25f + 0.75f * z) * starLight;
            stroke.setColor(withAlpha(z > 0.85f ? 0xFFCFE8FF : Color.WHITE, a));
            stroke.setStrokeWidth(1.6f + z * 2.6f);
            float len = Math.max(0.1f, scroll * z * 0.045f);
            c.drawLine(sx[i], sy[i], sx[i], sy[i] - len, stroke);
        }
    }

    private void drawShip(Canvas c) {
        boolean blink = invuln > 0f && state == PLAYING && ((int) (time * 14f)) % 2 == 0;
        float alpha = dashTime > 0f ? 0.55f : (blink ? 0.35f : 1f);

        if (dashTime > 0f) {
            for (int k = 1; k <= 3; k++) {
                c.save();
                c.translate(px, py + k * 26f);
                c.rotate(bank);
                fill.setColor(withAlpha(curAccent, 0.22f / k));
                c.drawPath(shipPath, fill);
                c.restore();
            }
        }

        glow(c, px, py, 110f, withAlpha(0xFF6EF0FF, 0.35f * alpha));
        c.save();
        c.translate(px, py);
        c.rotate(bank);
        fill.setColor(withAlpha(0xFFEAFBFF, alpha));
        c.drawPath(shipPath, fill);
        stroke.setColor(withAlpha(0xFF6EF0FF, alpha));
        stroke.setStrokeWidth(3f);
        c.drawPath(shipPath, stroke);
        fill.setColor(withAlpha(curAccent, alpha));
        c.drawCircle(0f, 2f, 6f, fill);
        c.restore();

        if (state == PLAYING || state == PAUSED) {
            // shield arcs: one bright arc per shield charge
            stroke.setStrokeWidth(4f);
            for (int s = 0; s < shields; s++) {
                float start = time * 70f + s * 120f;
                stroke.setColor(withAlpha(0xFF8FF6FF, 0.75f));
                rect.set(px - 46f, py - 46f, px + 46f, py + 46f);
                c.drawArc(rect, start, 96f, false, stroke);
            }
        }
    }

    private void drawObstacles(Canvas c) {
        for (int i = 0; i < obs.size(); i++) {
            Ob o = obs.get(i);
            switch (o.type) {
                case Layer.COMET:
                    drawComet(c, o);
                    break;
                case Layer.MINE:
                    drawMine(c, o);
                    break;
                case Layer.HOLE:
                    drawHole(c, o);
                    break;
                case Layer.RIFT:
                    drawRift(c, o);
                    break;
                default:
                    drawAsteroid(c, o);
            }
        }
    }

    private void drawAsteroid(Canvas c, Ob o) {
        glow(c, o.x, o.y, o.r * 1.8f, withAlpha(curAccent, 0.16f));
        c.save();
        c.translate(o.x, o.y);
        c.rotate(o.rot);
        tmpPath.reset();
        int n = o.shape.length;
        for (int k = 0; k < n; k++) {
            double a = k * Math.PI * 2 / n;
            float rr = o.r * o.shape[k];
            float x = (float) Math.cos(a) * rr, y = (float) Math.sin(a) * rr;
            if (k == 0) tmpPath.moveTo(x, y);
            else tmpPath.lineTo(x, y);
        }
        tmpPath.close();
        fill.setColor(0xFF2E2A3E);
        c.drawPath(tmpPath, fill);
        stroke.setColor(lerpColor(0xFF8D84A8, curAccent, 0.35f));
        stroke.setStrokeWidth(3.5f);
        c.drawPath(tmpPath, stroke);
        fill.setColor(0xFF1C1928);
        c.drawCircle(o.r * 0.25f, -o.r * 0.2f, o.r * 0.22f, fill);
        c.drawCircle(-o.r * 0.32f, o.r * 0.3f, o.r * 0.14f, fill);
        c.restore();
    }

    private void drawComet(Canvas c, Ob o) {
        if (o.warn > 0f) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(o.t * 22f);
            stroke.setColor(withAlpha(0xFFFF5A4A, 0.25f + 0.35f * pulse));
            stroke.setStrokeWidth(4f);
            for (float y = 0f; y < H; y += 44f) c.drawLine(o.x, y, o.x, y + 20f, stroke);
            float ty = 215f;
            fill.setColor(withAlpha(0xFFFF5A4A, 0.6f + 0.4f * pulse));
            tmpPath.reset();
            tmpPath.moveTo(o.x, ty - 30f);
            tmpPath.lineTo(o.x + 28f, ty + 20f);
            tmpPath.lineTo(o.x - 28f, ty + 20f);
            tmpPath.close();
            c.drawPath(tmpPath, fill);
            text.setTypeface(bold);
            text.setTextSize(34f);
            text.setColor(0xFF1A0505);
            c.drawText("!", o.x, ty + 15f, text);
            return;
        }
        glow(c, o.x, o.y, 70f, 0x88FFC46B);
        fill.setColor(Color.WHITE);
        c.drawCircle(o.x, o.y, o.r, fill);
    }

    private void drawMine(Canvas c, Ob o) {
        float pulse = 0.5f + 0.5f * (float) Math.sin(o.t * 5f);
        glow(c, o.x, o.y, 70f + pulse * 25f, withAlpha(0xFFFF3D6E, 0.55f));
        c.save();
        c.translate(o.x, o.y);
        c.rotate(o.t * 90f);
        stroke.setColor(0xFFFF7A9A);
        stroke.setStrokeWidth(4f);
        for (int k = 0; k < 8; k++) {
            c.drawLine(0f, 18f, 0f, 34f + pulse * 4f, stroke);
            c.rotate(45f);
        }
        c.restore();
        fill.setColor(0xFFFF3D6E);
        c.drawCircle(o.x, o.y, 18f, fill);
        fill.setColor(withAlpha(Color.WHITE, 0.6f + 0.4f * pulse));
        c.drawCircle(o.x, o.y, 8f, fill);
    }

    private void drawHole(Canvas c, Ob o) {
        stroke.setStrokeWidth(2f);
        stroke.setColor(withAlpha(0xFFFFB347, 0.12f));
        c.drawCircle(o.x, o.y, 300f, stroke);
        glow(c, o.x, o.y, 170f, 0x99FF9A3D);
        c.save();
        c.translate(o.x, o.y);
        c.rotate(-20f);
        c.scale(1f, 0.36f);
        for (int k = 0; k < 3; k++) {
            float rr = 62f + k * 22f;
            stroke.setStrokeWidth(10f - k * 2.5f);
            stroke.setColor(k == 0 ? 0xFFFFE2A8 : (k == 1 ? 0xCCFFB347 : 0x66FF7A2F));
            rect.set(-rr, -rr, rr, rr);
            c.drawArc(rect, o.t * 120f + k * 40f, 250f, false, stroke);
        }
        c.restore();
        fill.setColor(Color.BLACK);
        c.drawCircle(o.x, o.y, o.r, fill);
        stroke.setStrokeWidth(3f);
        stroke.setColor(0xFFFFE2A8);
        c.drawCircle(o.x, o.y, o.r + 2f, stroke);
    }

    private void drawRift(Canvas c, Ob o) {
        float left = o.gapX - o.gapW / 2f, right = o.gapX + o.gapW / 2f;
        int col = 0xFFE040FB;
        fill.setColor(withAlpha(col, 0.22f));
        c.drawRect(0f, o.y - 26f, left, o.y + 26f, fill);
        c.drawRect(right, o.y - 26f, W, o.y + 26f, fill);
        fill.setColor(withAlpha(col, 0.85f));
        c.drawRect(0f, o.y - o.r, left, o.y + o.r, fill);
        c.drawRect(right, o.y - o.r, W, o.y + o.r, fill);
        // jagged white tear along the bar
        stroke.setColor(withAlpha(Color.WHITE, 0.8f));
        stroke.setStrokeWidth(2.5f);
        tmpPath.reset();
        boolean started = false;
        for (float x = 0f; x <= W; x += 25f) {
            if (x > left && x < right) {
                started = false;
                continue;
            }
            float y = o.y + (float) Math.sin(x * 0.07f + o.t * 9f) * 6f;
            if (!started) {
                tmpPath.moveTo(x, y);
                started = true;
            } else {
                tmpPath.lineTo(x, y);
            }
        }
        c.drawPath(tmpPath, stroke);
        glow(c, left, o.y, 40f, 0xCCFFFFFF);
        glow(c, right, o.y, 40f, 0xCCFFFFFF);
    }

    private void drawPickups(Canvas c) {
        for (int i = 0; i < picks.size(); i++) {
            Pick p = picks.get(i);
            float bob = (float) Math.sin(p.t * 4f) * 4f;
            if (p.core) {
                glow(c, p.x, p.y + bob, 70f, 0xAA6EF0FF);
                stroke.setColor(0xFF8FF6FF);
                stroke.setStrokeWidth(4f);
                c.drawCircle(p.x, p.y + bob, 22f, stroke);
                stroke.setStrokeWidth(5f);
                c.drawLine(p.x - 10f, p.y + bob, p.x + 10f, p.y + bob, stroke);
                c.drawLine(p.x, p.y + bob - 10f, p.x, p.y + bob + 10f, stroke);
            } else {
                glow(c, p.x, p.y + bob, 34f, 0x88FFE27A);
                c.save();
                c.translate(p.x, p.y + bob);
                c.rotate(45f + p.t * 60f);
                fill.setColor(0xFFFFF3B0);
                c.drawRect(-8f, -8f, 8f, 8f, fill);
                c.restore();
            }
        }
    }

    private void drawParticles(Canvas c) {
        for (int i = 0; i < PMAX; i++) {
            float l = plife[i];
            if (l <= 0f) continue;
            float f = l / pmax[i];
            fill.setColor(withAlpha(pcol[i], f));
            c.drawCircle(ppx[i], ppy[i], psize[i] * (0.35f + 0.65f * f), fill);
        }
    }

    // ---- overlays --------------------------------------------------------------------------

    private void drawHud(Canvas c) {
        float top = 90f;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(medium);
        text.setTextSize(56f);
        text.setColor(Color.WHITE);
        c.drawText(String.format(Locale.US, "%,d ly", (int) distance), 40f, top + 20f, text);
        text.setTypeface(light);
        text.setTextSize(28f);
        text.setColor(withAlpha(lerpColor(curAccent, Color.WHITE, 0.4f), 0.95f));
        c.drawText(Layer.ALL[layerIdx].name.toUpperCase(Locale.US), 42f, top + 60f, text);

        // stardust counter
        text.setTextAlign(Paint.Align.RIGHT);
        text.setTypeface(medium);
        text.setTextSize(44f);
        text.setColor(0xFFFFF3B0);
        String ds = String.valueOf(dust);
        c.drawText(ds, W - 40f, top + 14f, text);
        float tw = text.measureText(ds);
        c.save();
        c.translate(W - 62f - tw, top);
        c.rotate(45f);
        fill.setColor(0xFFFFF3B0);
        c.drawRect(-9f, -9f, 9f, 9f, fill);
        c.restore();

        // shield pips
        for (int s = 0; s < 3; s++) {
            float cx = W - 52f - s * 34f, cy = top + 52f;
            if (s < shields) {
                fill.setColor(0xFF8FF6FF);
                c.drawCircle(cx, cy, 11f, fill);
            } else {
                stroke.setColor(withAlpha(0xFF8FF6FF, 0.4f));
                stroke.setStrokeWidth(3f);
                c.drawCircle(cx, cy, 10f, stroke);
            }
        }

        // progress toward the edge of the universe
        float barTop = top + 120f, barBottom = H - 260f, barX = W - 18f;
        stroke.setStrokeWidth(5f);
        stroke.setColor(withAlpha(Color.WHITE, 0.15f));
        c.drawLine(barX, barTop, barX, barBottom, stroke);
        for (int i = 1; i < Layer.ALL.length; i++) {
            float ly = barBottom - (barBottom - barTop) * (Layer.ALL[i].start / Layer.EDGE);
            fill.setColor(withAlpha(Layer.ALL[i].accent, distance >= Layer.ALL[i].start ? 0.9f : 0.35f));
            c.drawCircle(barX, ly, 6f, fill);
        }
        float prog = Math.min(1f, distance / Layer.EDGE);
        float my = barBottom - (barBottom - barTop) * prog;
        stroke.setColor(withAlpha(curAccent, 0.8f));
        c.drawLine(barX, barBottom, barX, my, stroke);
        fill.setColor(Color.WHITE);
        c.drawCircle(barX, my, 8f, fill);

        // dash readiness
        float dx = 86f, dy = H - 110f;
        boolean ready = dashCooldown <= 0f;
        if (ready) glow(c, dx, dy, 70f, withAlpha(curAccent, 0.35f + 0.15f * (float) Math.sin(time * 4f)));
        stroke.setStrokeWidth(5f);
        stroke.setColor(withAlpha(Color.WHITE, 0.15f));
        c.drawCircle(dx, dy, 38f, stroke);
        stroke.setColor(ready ? Color.WHITE : withAlpha(curAccent, 0.9f));
        float frac = ready ? 1f : 1f - dashCooldown / DASH_COOLDOWN;
        rect.set(dx - 38f, dy - 38f, dx + 38f, dy + 38f);
        c.drawArc(rect, -90f, 360f * frac, false, stroke);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(medium);
        text.setTextSize(22f);
        text.setColor(withAlpha(Color.WHITE, ready ? 1f : 0.5f));
        c.drawText("DASH", dx, dy + 8f, text);

        // layer banner
        if (bannerTime < 3.6f) {
            float a;
            if (bannerTime < 0.5f) a = bannerTime / 0.5f;
            else if (bannerTime > 2.8f) a = Math.max(0f, (3.6f - bannerTime) / 0.8f);
            else a = 1f;
            Layer L = Layer.ALL[layerIdx];
            boolean beyond = layerIdx == Layer.ALL.length - 1;
            float by0 = H * 0.3f;
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(medium);
            text.setTextSize(26f);
            text.setLetterSpacing(0.3f);
            text.setColor(withAlpha(L.accent, a));
            c.drawText(beyond ? "THE UNIVERSE IS BEHIND YOU" :
                    String.format(Locale.US, "LAYER %d OF %d", layerIdx + 1, Layer.ALL.length - 1), W / 2f,
                    by0 - (beyond ? 120f : 80f), text);
            text.setLetterSpacing(0.08f);
            text.setTypeface(light);
            text.setTextSize(beyond ? 110f : 76f);
            text.setColor(withAlpha(Color.WHITE, a));
            c.drawText(beyond ? "BEYOND" : L.name, W / 2f, by0, text);
            text.setLetterSpacing(0f);
            text.setTextSize(32f);
            text.setColor(withAlpha(Color.WHITE, a * 0.75f));
            c.drawText(beyond ? "You escaped. Stardust and distance now count double." : L.subtitle,
                    W / 2f, by0 + 56f, text);
        }
    }

    private void drawTitle(Canvas c) {
        float cy = H * 0.34f;
        glow(c, W / 2f, cy - 30f, 420f, withAlpha(curAccent, 0.35f));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(light);
        text.setLetterSpacing(0.32f);
        text.setTextSize(150f);
        text.setColor(Color.WHITE);
        c.drawText("ESCAPE", W / 2f + 24f, cy, text);
        text.setLetterSpacing(0.12f);
        text.setTextSize(30f);
        text.setColor(withAlpha(0xFFBFD8FF, 0.9f));
        c.drawText("A JOURNEY BEYOND THE EDGE OF THE UNIVERSE", W / 2f, cy + 70f, text);
        text.setLetterSpacing(0f);

        float pulse = 0.55f + 0.45f * (float) Math.sin(time * 3.2f);
        text.setTypeface(medium);
        text.setTextSize(44f);
        text.setLetterSpacing(0.2f);
        text.setColor(withAlpha(Color.WHITE, pulse));
        c.drawText("TAP TO LAUNCH", W / 2f, H * 0.78f, text);
        text.setLetterSpacing(0f);

        text.setTypeface(light);
        text.setTextSize(30f);
        text.setColor(withAlpha(0xFFFFF3B0, 0.9f));
        String rec = best > 0 ? String.format(Locale.US, "Best score %,d", best) : "Six layers of space stand between you and freedom";
        c.drawText(rec, W / 2f, H * 0.78f + 64f, text);
        if (escapes > 0) {
            text.setColor(withAlpha(0xFF5CFFC8, 0.9f));
            c.drawText(String.format(Locale.US, "Escaped the universe %d %s", escapes, escapes == 1 ? "time" : "times"),
                    W / 2f, H * 0.78f + 106f, text);
        }

        text.setTextSize(27f);
        text.setColor(withAlpha(Color.WHITE, 0.6f));
        c.drawText("Drag anywhere to steer  \u00B7  Double-tap to phase-dash", W / 2f, H - 130f, text);
        c.drawText("Collect stardust  \u00B7  Grab blue cores for shields", W / 2f, H - 88f, text);
    }

    private void drawPaused(Canvas c) {
        c.drawColor(0x99000000);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(light);
        text.setLetterSpacing(0.3f);
        text.setTextSize(90f);
        text.setColor(Color.WHITE);
        c.drawText("PAUSED", W / 2f + 14f, H * 0.42f, text);
        text.setLetterSpacing(0f);
        text.setTextSize(34f);
        text.setColor(withAlpha(Color.WHITE, 0.75f));
        c.drawText("Tap to resume", W / 2f, H * 0.42f + 80f, text);
        c.drawText("Press back again to leave this run", W / 2f, H * 0.42f + 130f, text);
    }

    private void drawGameOver(Canvas c) {
        float a = Math.min(1f, stateTime / 0.6f);
        c.drawColor(withAlpha(0xFF000000, 0.55f * a));
        text.setTextAlign(Paint.Align.CENTER);
        float y = H * 0.26f;
        text.setTypeface(medium);
        text.setLetterSpacing(0.3f);
        text.setTextSize(26f);
        text.setColor(withAlpha(0xFFFF7A6E, a));
        c.drawText(escaped ? "LOST SOMEWHERE BEYOND" : "THE UNIVERSE PULLED YOU BACK", W / 2f, y - 90f, text);
        text.setTypeface(light);
        text.setLetterSpacing(0.2f);
        text.setTextSize(92f);
        text.setColor(withAlpha(Color.WHITE, a));
        c.drawText("SIGNAL LOST", W / 2f + 10f, y, text);
        text.setLetterSpacing(0f);

        y += 120f;
        row(c, "Distance", String.format(Locale.US, "%,d ly", (int) distance), y, a);
        row(c, "Reached", Layer.ALL[reachedLayer].name, y + 60f, a);
        row(c, "Stardust", String.valueOf(dust), y + 120f, a);

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(light);
        text.setTextSize(30f);
        text.setColor(withAlpha(Color.WHITE, 0.7f * a));
        c.drawText("SCORE", W / 2f, y + 230f, text);
        text.setTypeface(medium);
        text.setTextSize(110f);
        text.setColor(withAlpha(newBest ? 0xFFFFE27A : Color.WHITE, a));
        c.drawText(String.format(Locale.US, "%,d", lastScore), W / 2f, y + 340f, text);
        text.setTypeface(light);
        text.setTextSize(32f);
        if (newBest) {
            text.setColor(withAlpha(0xFFFFE27A, a));
            c.drawText("New best!", W / 2f, y + 395f, text);
        } else {
            text.setColor(withAlpha(Color.WHITE, 0.65f * a));
            c.drawText(String.format(Locale.US, "Best %,d", best), W / 2f, y + 395f, text);
        }

        if (stateTime > 1.0f) {
            float pulse = 0.55f + 0.45f * (float) Math.sin(time * 3.2f);
            text.setTypeface(medium);
            text.setTextSize(42f);
            text.setLetterSpacing(0.2f);
            text.setColor(withAlpha(Color.WHITE, pulse));
            c.drawText("TAP TO TRY AGAIN", W / 2f, H * 0.86f, text);
            text.setLetterSpacing(0f);
        }
    }

    private void row(Canvas c, String label, String value, float y, float a) {
        text.setTypeface(light);
        text.setTextSize(36f);
        text.setTextAlign(Paint.Align.LEFT);
        text.setColor(withAlpha(Color.WHITE, 0.65f * a));
        c.drawText(label, 220f, y, text);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(withAlpha(Color.WHITE, a));
        c.drawText(value, W - 220f, y, text);
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** Soft radial glow. Shaders are unit-sized and cached per colour, then scaled into place. */
    private void glow(Canvas c, float x, float y, float r, int color) {
        if (Color.alpha(color) == 0 || r <= 0f) return;
        Shader s = glowCache.get(color);
        if (s == null) {
            if (glowCache.size() > 256) glowCache.clear();
            s = new RadialGradient(0f, 0f, 1f, new int[]{color, withAlpha(color, Color.alpha(color) / 255f * 0.35f), color & 0x00FFFFFF},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            glowCache.put(color, s);
        }
        glowPaint.setShader(s);
        c.save();
        c.translate(x, y);
        c.scale(r, r);
        c.drawCircle(0f, 0f, 1f, glowPaint);
        c.restore();
    }

    private static int withAlpha(int color, float a) {
        int alpha = (int) (Math.max(0f, Math.min(1f, a)) * 255f);
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static int lerpColor(int a, int b, float t) {
        if (a == b) return a;
        int out = 0;
        for (int shift = 24; shift >= 0; shift -= 8) {
            int ca = (a >>> shift) & 0xFF, cb = (b >>> shift) & 0xFF;
            int d = cb - ca;
            int step = Math.round(d * t);
            if (step == 0 && d != 0) step = d > 0 ? 1 : -1; // always make progress
            out |= ((ca + step) & 0xFF) << shift;
        }
        return out;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
