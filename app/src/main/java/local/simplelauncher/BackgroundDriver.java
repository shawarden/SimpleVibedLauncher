package local.simplelauncher;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/**
 * Slowly drifts a view's background colour. The colour state is shared, so the home screen, the apps
 * drawer and the settings screen carry on from the same colour instead of restarting. The brightness
 * limit comes from the settings each time {@link #start} is called.
 */
final class BackgroundDriver {
    private static ColorDrift drift;
    private static int driftMax;
    private static int driftStep;
    private static long last;

    private final View view;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running;
    private int lastColor = 0;
    private final PictureDrawable pictureDrawable = new PictureDrawable();
    private boolean usingPictures;         // the view's background is the picture slideshow, not a colour
    private float gain;                    // picture brightness for the Background brightness setting

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            long delay = 100;
            // The picture slideshow, if it is on and the first picture has loaded; otherwise the colours.
            // The pictures change at the pace of the colour cycle (see Pictures.tick).
            if (Pictures.enabled()) Pictures.tick(true);
            if (Pictures.ready()) {
                if (!usingPictures) {
                    usingPictures = true;
                    view.setBackground(pictureDrawable);
                }
                pictureDrawable.setGain(gain);
                pictureDrawable.invalidateSelf();
                if (Pictures.fading()) delay = 33;       // smooth while two pictures are blending
            } else {
                if (usingPictures) {
                    usingPictures = false;
                    lastColor = 0;                       // put the colour back
                }
                drift.advance(Math.min(now - last, 1000L), true, Config.BG_STEP_MIN_MS, Config.BG_STEP_MAX_MS);
                int color = drift.color();
                if (color != lastColor) {
                    lastColor = color;
                    view.setBackgroundColor(color);
                }
            }
            last = now;
            if (running) handler.postDelayed(this, delay);
        }
    };

    BackgroundDriver(View view) {
        this.view = view;
    }

    /** The colour the background has right now (the screensaver starts from it and returns to it). */
    static int currentColor() {
        return drift == null ? 0xFF000000 : drift.color();
    }

    /** True while the screens' background is the picture slideshow (the home screen leaves it alone then). */
    boolean usingPictures() {
        return usingPictures;
    }

    void start() {
        if (running) return;
        running = true;
        Tuning.ensureLoaded(view.getContext());
        int max = Prefs.bgMax(view.getContext());
        Pictures.ensure(view.getContext());
        gain = Pictures.gain(max);
        usingPictures = false;            // the view's background may have been changed since; the tick sets it again
        lastColor = 0;
        if (drift == null || max != driftMax || Config.STEP != driftStep) {
            drift = new ColorDrift(max, Config.STEP, new Random());
            driftMax = max;
            driftStep = Config.STEP;
        }
        last = SystemClock.uptimeMillis();
        handler.post(tick);
    }

    void stop() {
        running = false;
        handler.removeCallbacks(tick);
    }
}
