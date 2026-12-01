package local.simplelauncher;

import java.util.Random;

/**
 * Everything that happens in the screensaver, apart from drawing it:
 * <ol>
 * <li>FALL: the home screen's pieces are released and fall away under gravity, the background morphs to the
 *     screensaver colours, and the clock (released too, but it bounces) grows to its screensaver size.</li>
 * <li>SAVER: the clock bounces for ever (gravity or clean bounce), stepping the colour on each bounce. In
 *     gravity mode there is an alternative, "breathing": the background is black when the clock is at the
 *     bottom and rises to a random colour as the clock rises; a new random colour is picked at each landing.</li>
 * <li>RETURN: after a wake-up, the pieces spring back to their places, the clock shrinks and springs home,
 *     and the background morphs back to the home colour.</li>
 * </ol>
 * Started from the apps drawer instead ({@link #fromDrawer}) there is no clock to start with: the "Apps" title is one
 * of the falling pieces, and where it reaches the bottom of the screen it is swapped for the clock, which bounces off
 * the floor from there. On the way back the clock drops out through the floor while the pieces spring home.
 * The plain screensaver (system daydream) skips straight to SAVER. No Android classes in here, so it can be
 * tested on a plain JVM. Units are pixels and seconds.
 */
final class SaverCore {
    enum Phase { FALL, SAVER, RETURN, DONE }

    private static final float SUB = 1f / 240f;    // physics step

    private final boolean gravityMode;
    private boolean breathe;                        // gravity mode only: the background follows the clock's height
    private final int saverMax;
    private final Random rnd;
    private final int[] peak = new int[3];          // the colour the background reaches at the top, per channel
    private final int level;
    private final int homeColor;
    private final ColorDrift drift;
    private final BounceSim sim;
    private final Debris debris;                    // null for the plain screensaver
    private final float screenW, screenH;
    private final float clockHomeX, clockHomeY;

    private Phase phase;
    private float grow;                             // 0 = clock at home size, 1 = at screensaver size
    private float tPhase;                           // seconds spent in this phase
    private int bgColor;
    private int returnFromColor;
    private boolean pictures;                       // pictures instead of colours: the brightness is a gain, not a colour
    private float homeGain, saverGain, gain, returnFromGain;
    private boolean drawer;                         // started from the apps drawer (see fromDrawer)
    private int swapIndex = -1;                     // the piece (the "Apps" title) that turns into the clock
    private boolean clockPending;                   // drawer start: the clock does not exist until the title lands
    private boolean clockGone;                      // drawer return: the clock has fallen out of the screen
    private Spring clockSpring;
    private float msCarry;

    private SaverCore(Random rnd, int saverMax, boolean gravityMode, boolean breathe, int level,
                      float screenW, float screenH, int homeColor, Debris debris,
                      float clockHomeX, float clockHomeY) {
        this.gravityMode = gravityMode;
        this.breathe = breathe && gravityMode;      // there is no up and down arc without gravity
        this.saverMax = saverMax;
        this.rnd = rnd;
        newPeaks();
        this.level = level;
        this.screenW = screenW;
        this.screenH = screenH;
        this.homeColor = homeColor;
        this.debris = debris;
        this.clockHomeX = clockHomeX;
        this.clockHomeY = clockHomeY;
        this.drift = new ColorDrift(saverMax, Config.STEP, rnd);
        // The colour only steps on bounces once the transition is over.
        this.sim = new BounceSim(rnd, () -> {
            if (phase == Phase.SAVER && !this.breathe) drift.nudge(Config.SAVER_FADE_MS);
        });
    }

    /** Picks the colour reached at the top of the bounce: each channel anywhere from 0 to the brightness limit. */
    private void newPeaks() {
        for (int i = 0; i < 3; i++) peak[i] = rnd.nextInt(saverMax + 1);
    }

    /**
     * The breathing colour: black with the clock on the bottom edge, the full peak colour at the top of the
     * screen, in proportion to the clock's height in between.
     */
    private int breathColor() {
        if (clockPending) return 0xFF000000;       // the clock is still to land: black, as at the floor
        float maxY = sim.maxY();
        float f = maxY <= 0f ? 1f : Math.max(0f, Math.min(1f, 1f - sim.y / maxY));
        return 0xFF000000 | (Math.round(peak[0] * f) << 16) | (Math.round(peak[1] * f) << 8) | Math.round(peak[2] * f);
    }

    /** What the background is heading for while the transition runs, and the colour it has afterwards. */
    private int saverBackground() {
        return breathe ? breathColor() : drift.color();
    }

    /** The plain screensaver: a bouncing clock on a dim colour, nothing else. */
    static SaverCore plain(Random rnd, int saverMax, boolean gravityMode, int level,
                           float screenW, float screenH, float boxW, float boxH) {
        return plain(rnd, saverMax, gravityMode, false, level, screenW, screenH, boxW, boxH);
    }

    /** As above; with breathe (and gravity) the background follows the clock's height. */
    static SaverCore plain(Random rnd, int saverMax, boolean gravityMode, boolean breathe, int level,
                           float screenW, float screenH, float boxW, float boxH) {
        SaverCore c = new SaverCore(rnd, saverMax, gravityMode, breathe, level, screenW, screenH, 0, null, 0f, 0f);
        c.phase = Phase.SAVER;
        c.grow = 1f;
        c.sim.reset(screenW, screenH, boxW, boxH, gravityMode, level);
        c.bgColor = c.saverBackground();
        return c;
    }

    /**
     * The screensaver starting from the home screen. The clock box starts at (clockX, clockY) with the given
     * size (its size at home); debris holds the pieces to let fall.
     */
    static SaverCore fromHome(Random rnd, int saverMax, boolean gravityMode, int level,
                              float screenW, float screenH, int homeColor, Debris debris,
                              float clockX, float clockY, float boxW, float boxH) {
        return fromHome(rnd, saverMax, gravityMode, false, level, screenW, screenH, homeColor, debris,
                clockX, clockY, boxW, boxH);
    }

    /** As above; with breathe (and gravity) the background follows the clock's height. */
    static SaverCore fromHome(Random rnd, int saverMax, boolean gravityMode, boolean breathe, int level,
                              float screenW, float screenH, int homeColor, Debris debris,
                              float clockX, float clockY, float boxW, float boxH) {
        SaverCore c = new SaverCore(rnd, saverMax, gravityMode, breathe, level, screenW, screenH,
                homeColor, debris, clockX, clockY);
        c.phase = Phase.FALL;
        c.grow = 0f;
        c.bgColor = homeColor;
        int lv = Math.max(0, Math.min(2, level));
        // Everything falls under the Gravity strength setting, whichever way the clock moves later.
        debris.release(screenW, screenH, Config.GRAVITY * Config.GRAVITY_SCALE[lv] * screenH);
        c.sim.releaseAt(screenW, screenH, boxW, boxH, clockX, clockY, level);
        return c;
    }

    /**
     * The screensaver starting from the apps drawer. debris holds the drawer's pieces, among them the title, whose
     * index is swapIndex: it falls like the rest, and when it reaches the bottom of the screen it is replaced by the
     * clock, which bounces up off the floor with the speed the title landed at.
     */
    static SaverCore fromDrawer(Random rnd, int saverMax, boolean gravityMode, boolean breathe, int level,
                                float screenW, float screenH, int homeColor, Debris debris, int swapIndex) {
        SaverCore c = new SaverCore(rnd, saverMax, gravityMode, breathe, level, screenW, screenH,
                homeColor, debris, 0f, 0f);
        c.phase = Phase.FALL;
        c.grow = 0f;
        c.bgColor = homeColor;
        c.drawer = true;
        c.clockPending = true;
        c.swapIndex = swapIndex;
        if (swapIndex >= 0 && swapIndex < debris.count()) debris.keepOnScreen(swapIndex);   // the title must reach the floor
        int lv = Math.max(0, Math.min(2, level));
        debris.release(screenW, screenH, Config.GRAVITY * Config.GRAVITY_SCALE[lv] * screenH);
        return c;
    }

    /** Puts the clock on the floor where the title landed (or, if it never does, where it would have been). */
    private void launchClock(float boxW, float boxH) {
        float x, vx, vy;
        boolean haveTitle = swapIndex >= 0 && swapIndex < debris.count() && !debris.isGone(swapIndex);
        if (haveTitle) {
            x = debris.x(swapIndex);
            vx = debris.vx(swapIndex);
            vy = -Math.abs(debris.vy(swapIndex));        // bounces back up off the floor
            debris.remove(swapIndex);
        } else {
            x = 0.05f * screenW;
            vx = (rnd.nextBoolean() ? 1f : -1f) * Config.DRIFT_MIN * screenW;
            vy = 0f;
        }
        sim.launchAt(screenW, screenH, boxW, boxH, x, vx, vy, level);
        clockPending = false;
    }

    /**
     * Advance by dt seconds. boxW and boxH are the clock's current size, which the caller measures from the
     * text at the current {@link #grow()}.
     */
    void step(float dt, float boxW, float boxH) {
        if (phase == Phase.DONE) return;
        tPhase += dt;
        switch (phase) {
            case FALL:
                if (!clockPending) {
                    grow = Math.min(1f, grow + dt / Config.GROW_S);
                    sim.setBox(boxW, boxH);
                }
                for (float left = dt; left > 0f; left -= SUB) {
                    float s = Math.min(left, SUB);
                    if (!clockPending) {
                        sim.step(s);
                        if (breathe && sim.floorBounced()) newPeaks();   // the background is black at the landing
                    }
                    debris.step(s);
                    if (clockPending) {
                        boolean titleLanded = swapIndex >= 0 && swapIndex < debris.count()
                                && !debris.isGone(swapIndex) && debris.reachedBottom(swapIndex);
                        boolean noTitle = swapIndex < 0 || swapIndex >= debris.count() || debris.isGone(swapIndex);
                        if (titleLanded || noTitle || tPhase > 8f) launchClock(boxW, boxH);
                    }
                }
                bgColor = blend(homeColor, saverBackground(), smooth(Math.min(1f, tPhase / Config.FALL_FADE_S)));
                gain = homeGain + (saverGain - homeGain) * smooth(Math.min(1f, tPhase / Config.FALL_FADE_S));
                if (!clockPending && debris.allGone() && tPhase >= Config.FALL_FADE_S && grow >= 1f) {
                    phase = Phase.SAVER;
                    tPhase = 0f;
                    if (!gravityMode) sim.toCleanBounce(level);
                }
                break;

            case SAVER:
                sim.setBox(boxW, boxH);
                for (float left = dt; left > 0f; left -= SUB) {
                    sim.step(Math.min(left, SUB));
                    if (breathe && sim.floorBounced()) newPeaks();
                }
                msCarry += dt * 1000f;
                long whole = (long) msCarry;
                msCarry -= whole;
                if (whole > 0) drift.advance(whole, false, 0, 0);
                bgColor = saverBackground();
                gain = saverGain;
                break;

            case RETURN:
                if (!drawer) grow = Math.max(0f, grow - dt / Config.RETURN_SHRINK_S);
                for (float left = dt; left > 0f; left -= SUB) {
                    float s = Math.min(left, SUB);
                    debris.step(s);
                    if (!drawer) {
                        clockSpring.step(s);
                    } else if (!clockGone) {
                        sim.step(s);                               // falling out through the open floor
                        if (sim.y >= screenH) clockGone = true;
                    }
                }
                bgColor = blend(returnFromColor, homeColor, smooth(Math.min(1f, tPhase / Config.RETURN_S)));
                gain = returnFromGain + (homeGain - returnFromGain) * smooth(Math.min(1f, tPhase / Config.RETURN_S));
                boolean clockDone = drawer ? clockGone : (clockSpring.settled && grow <= 0f);
                boolean settled = debris.allSettled() && clockDone;
                if (tPhase >= Config.RETURN_MAX_S || (settled && tPhase >= Config.RETURN_S)) {
                    debris.snapHome();
                    if (drawer) {
                        clockGone = true;
                    } else {
                        clockSpring.snap();
                        grow = 0f;
                    }
                    bgColor = homeColor;
                    gain = homeGain;
                    phase = Phase.DONE;
                }
                break;

            default:
                break;
        }
    }

    /** The user is back: start the return to the home screen (the plain screensaver just ends). */
    void wake() {
        if (phase == Phase.RETURN || phase == Phase.DONE) return;
        if (debris == null) {
            phase = Phase.DONE;
            return;
        }
        returnFromColor = bgColor;
        returnFromGain = gain;
        debris.beginReturn();
        if (drawer) {
            // No clock to send home: it drops out through the floor while the pieces spring back.
            if (clockPending) {
                clockGone = true;            // woken before the title landed: the clock never appeared
            } else {
                int lv = Math.max(0, Math.min(2, level));
                sim.dropOut(Config.GRAVITY * Config.GRAVITY_SCALE[lv] * screenH);
            }
            phase = Phase.RETURN;
            tPhase = 0f;
            return;
        }
        float dist = Math.max(60f, (float) Math.hypot(sim.x - clockHomeX, sim.y - clockHomeY));
        float over = Math.max(0.03f, Math.min(0.14f, 0.9f * Math.max(clockHomeY, 0f) / dist));
        clockSpring = new Spring(sim.x, sim.y, sim.vx(), sim.vy(), clockHomeX, clockHomeY,
                (float) (2.0 * Math.PI) * 1.1f, Spring.zetaFor(over));
        phase = Phase.RETURN;
        tPhase = 0f;
    }

    /**
     * Show pictures instead of colours. homeGain and saverGain (0..1) are how bright the picture is at home and
     * in the screensaver; the gain moves between them as the colours would. Call straight after creating the
     * core. The background does not breathe with pictures: the picture keeps its brightness as the clock bounces.
     */
    void usePictures(float homeGain, float saverGain) {
        pictures = true;
        breathe = false;
        this.homeGain = homeGain;
        this.saverGain = saverGain;
        gain = phase == Phase.SAVER ? saverGain : homeGain;
    }

    boolean pictures() { return pictures; }

    /** Picture brightness, 0..1 (only meaningful after {@link #usePictures}). */
    float gain() { return gain; }

    /** True once if the clock has hit the left or right edge since this was last asked. */
    boolean sideBounced() { return sim.sideBounced(); }

    /** False while the clock does not exist (the drawer's title is still falling) and once it has dropped away. */
    boolean clockVisible() { return !clockPending && !(drawer && clockGone); }

    Phase phase() { return phase; }

    int bgColor() { return bgColor; }

    /** 0 while the clock is at its home size, 1 at its screensaver size. */
    float grow() { return grow; }

    /** Top-left of the clock box. */
    float clockX() { return clockSpring != null && onWayHome() ? clockSpring.x : sim.x; }

    float clockY() { return clockSpring != null && onWayHome() ? clockSpring.y : sim.y; }

    Debris debris() { return debris; }

    // for tests
    int saverColor() { return drift.color(); }
    boolean breathing() { return breathe; }
    int peak(int channel) { return peak[channel]; }
    BounceSim sim() { return sim; }

    private boolean onWayHome() { return phase == Phase.RETURN || phase == Phase.DONE; }

    static float smooth(float f) { return f * f * (3f - 2f * f); }

    /** Blend two ARGB colours; e = 0 gives a, e = 1 gives b exactly. */
    static int blend(int a, int b, float e) {
        int out = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            int ca = (a >>> sh) & 0xFF;
            int cb = (b >>> sh) & 0xFF;
            out |= (Math.round(ca + (cb - ca) * e) & 0xFF) << sh;
        }
        return out;
    }
}
