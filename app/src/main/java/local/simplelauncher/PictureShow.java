package local.simplelauncher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Which picture is showing, which one is fading in over it, and when to change. Pictures come round in a
 * random order, every one of them once before any is repeated, and never the same one twice in a row.
 * <p>
 * A change is asked for with {@link #requestChange}; it starts as soon as the next picture is loaded (the
 * caller says so in {@link #step}) and no other change is under way. A request made while a change is
 * under way is kept and starts when that one finishes (only one is kept). On the home screen
 * {@link #auto} asks for changes at random times. No Android classes in here, so it can be tested on a plain JVM.
 */
final class PictureShow {
    private final int count;
    private final Random rnd;
    private final List<Integer> bag = new ArrayList<>();
    private int cur;
    private int next;                 // the picture that will fade in next (already chosen so it can be loaded early)
    private boolean fading;
    private float progress;           // 0..1 through the fade
    private float fadeS = 1f;
    private boolean pending;
    private float pendingFadeS;
    private float timer = -1f;        // seconds until the next automatic change

    PictureShow(int count, Random rnd) {
        this.count = Math.max(0, count);
        this.rnd = rnd;
        if (this.count > 0) {
            cur = pick(-1);
            next = pick(cur);
        } else {
            cur = next = -1;
        }
    }

    int count() { return count; }

    /** The picture showing (fully, or underneath a fade); -1 if there are no pictures. */
    int current() { return cur; }

    /** The picture that will fade in at the next change (or is fading in now); -1 if there is only one picture. */
    int upcoming() { return count < 2 ? -1 : next; }

    boolean fading() { return fading; }

    /** How far the upcoming picture has faded in, eased: 0 = only the current picture, 1 = only the upcoming one. */
    float mix() {
        float p = Math.max(0f, Math.min(1f, progress));
        return fading ? p * p * (3f - 2f * p) : 0f;
    }

    /** Ask for a change of picture, fading over fadeSeconds. */
    void requestChange(float fadeSeconds) {
        if (count < 2) return;
        pending = true;
        pendingFadeS = Math.max(0.05f, fadeSeconds);
    }

    /**
     * Move time on by dt seconds. nextReady says whether the upcoming picture is loaded. Returns true when a fade
     * has just finished (the upcoming picture is now the current one, and a new upcoming one has been chosen).
     */
    boolean step(float dt, boolean nextReady) {
        if (fading) {
            progress += dt / fadeS;
            if (progress >= 1f) {
                fading = false;
                progress = 0f;
                cur = next;
                next = pick(cur);
                return true;
            }
            return false;
        }
        if (pending && nextReady && count >= 2) {
            pending = false;
            fading = true;
            progress = 0f;
            fadeS = pendingFadeS;
        }
        return false;
    }

    /**
     * Automatic changes at random intervals between minS and maxS seconds (the home screen's colour-cycle time).
     * Each change fades for fadeFraction of its interval, and then the picture rests until the interval is up.
     */
    void auto(float dt, float minS, float maxS, float fadeFraction) {
        if (count < 2) return;
        if (timer < 0f) timer = interval(minS, maxS);
        timer -= dt;
        if (timer <= 0f) {
            float t = interval(minS, maxS);
            timer = t;
            requestChange(t * Math.max(0.05f, Math.min(1f, fadeFraction)));
        }
    }

    private float interval(float minS, float maxS) {
        float lo = Math.max(0.1f, Math.min(minS, maxS));
        float hi = Math.max(lo, Math.max(minS, maxS));
        return lo + rnd.nextFloat() * (hi - lo);
    }

    /** Next picture from the shuffled bag; when the bag is empty it is refilled, avoiding an immediate repeat. */
    private int pick(int not) {
        if (bag.isEmpty()) {
            for (int i = 0; i < count; i++) bag.add(i);
            Collections.shuffle(bag, rnd);
            if (count > 1 && bag.get(bag.size() - 1) == not) {          // the last one is taken first
                Collections.swap(bag, bag.size() - 1, rnd.nextInt(bag.size() - 1));
            }
        }
        return bag.remove(bag.size() - 1);
    }

    /**
     * The part of a picture (width bw, height bh) that fills a w x h area without distorting it, centred. Fills
     * out = {left, top, right, bottom} in the picture's own pixels.
     */
    static void crop(int bw, int bh, int w, int h, float[] out) {
        crop(bw, bh, w, h, 0.5f, 0.5f, out);
    }

    /**
     * As above, but with the picture lined up to a side instead of the middle when it has to be cut: ax is 0 for
     * the left edge, 0.5 for the centre and 1 for the right edge; ay is 0 for the top, 0.5 and 1 for the bottom.
     * (A picture of the same shape as the area is not cut, so it makes no difference.)
     */
    static void crop(int bw, int bh, int w, int h, float ax, float ay, float[] out) {
        float scale = Math.max((float) w / bw, (float) h / bh);
        float sw = w / scale, sh = h / scale;
        out[0] = (bw - sw) * ax;
        out[1] = (bh - sh) * ay;
        out[2] = out[0] + sw;
        out[3] = out[1] + sh;
    }

    /** A random alignment: 0, 0.5 or 1 (left / centre / right, or top / centre / bottom), each equally likely. */
    static float randomAnchor(Random rnd) {
        return rnd.nextInt(3) * 0.5f;
    }
}
