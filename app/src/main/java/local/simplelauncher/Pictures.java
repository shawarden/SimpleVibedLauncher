package local.simplelauncher;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The picture slideshow that can be used instead of the colour-shifting backgrounds: every image file in the
 * Pictures folder, shown dimmed and fading from one to the next. There is one slideshow for the whole app, so the
 * home screen, the other screens and the screensaver carry on from the same picture. Everything here runs on the
 * main thread except the folder scan and the decoding of pictures, which run on a background thread.
 * The order and timing are in {@link PictureShow}.
 */
final class Pictures {
    private Pictures() {}

    static final int REQUEST_CODE = 41;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String[] EXTENSIONS = { ".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif" };

    private static Context appContext;
    private static boolean enabled;             // the setting is on and the permission is granted
    private static int generation;              // changes on every reload, so late results from the old list are dropped
    private static List<String> paths;          // null until the folder has been scanned
    private static boolean scanning;
    private static PictureShow show;
    private static Bitmap curBmp, nextBmp;
    private static float curAx = 0.5f, curAy = 0.5f, nextAx = 0.5f, nextAy = 0.5f;   // where each picture is lined up when it has to be cut
    private static int nextBmpIndex = -1;
    private static boolean loadingCur, loadingNext;
    private static long lastTick;
    private static int screenW = 1920, screenH = 1080;

    private static final Random RND = new Random();
    private static final Paint PAINT = new Paint(Paint.FILTER_BITMAP_FLAG);
    private static final Rect SRC = new Rect();
    private static final Rect DST = new Rect();
    private static final float[] CROP = new float[4];
    private static int filterLevel = -1;

    // ---------------------------------------------------------------- permission

    /** The permission needed to read the Pictures folder: new on Android 13, the old storage one before. */
    static String permission() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    static boolean permitted(Context c) {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED;
    }

    /** Asks the person for the permission (a system dialog); the answer arrives in the activity's onRequestPermissionsResult. */
    static void askPermission(Activity a) {
        if (Build.VERSION.SDK_INT >= 23) a.requestPermissions(new String[] { permission() }, REQUEST_CODE);
    }

    // ---------------------------------------------------------------- state

    /**
     * Call when a screen comes to the front: notes whether pictures are wanted and permitted, and starts
     * scanning the folder the first time.
     */
    static void ensure(Context c) {
        Context app = c.getApplicationContext();
        appContext = app;
        enabled = Prefs.picturesWanted(app) && permitted(app);
        if (!enabled) return;
        android.util.DisplayMetrics dm = app.getResources().getDisplayMetrics();
        screenW = Math.max(1, dm.widthPixels);
        screenH = Math.max(1, dm.heightPixels);
        if (paths == null && !scanning) scan();
    }

    /** Forget everything and scan the folder again (after the setting changed or the permission was given). */
    static void reload(Context c, Runnable whenScanned) {
        generation++;
        paths = null;
        scanning = false;
        show = null;
        curBmp = nextBmp = null;
        nextBmpIndex = -1;
        loadingCur = loadingNext = false;
        afterScan = whenScanned;
        ensure(c);
        if (!enabled && whenScanned != null) whenScanned.run();
    }

    private static Runnable afterScan;

    /** Number of pictures found in the last scan (0 before the scan finishes). */
    static int count() {
        return paths == null ? 0 : paths.size();
    }

    static boolean enabled() {
        return enabled;
    }

    /** True when there is a picture on screen to draw (otherwise the colour background is used). */
    static boolean ready() {
        return enabled && show != null && curBmp != null;
    }

    static boolean fading() {
        return show != null && show.fading();
    }

    /** How bright a picture is for a given brightness setting (the colour channel limit, out of 255). */
    static float gain(int brightnessMax) {
        return Math.max(0f, Math.min(1f, brightnessMax / 255f * Config.PICTURE_GAIN));
    }

    /** Fade to another picture (the screensaver asks this on each left or right bounce). */
    static void requestChange(float fadeSeconds) {
        if (show != null) show.requestChange(fadeSeconds);
    }

    /**
     * Move the slideshow on to now. With auto, pictures change by themselves at the pace of the colour cycle
     * (the home screen); without it they change only when {@link #requestChange} is called (the screensaver).
     */
    static void tick(boolean auto) {
        long now = SystemClock.uptimeMillis();
        float dt = lastTick == 0 ? 0f : Math.min(0.25f, (now - lastTick) / 1000f);
        lastTick = now;
        if (!enabled || show == null) return;
        if (show.current() < 0) return;               // no pictures
        if (curBmp == null) {
            if (!loadingCur) loadCurrent();
            return;
        }
        boolean nextReady = nextBmp != null && nextBmpIndex == show.upcoming();
        if (auto) {
            show.auto(dt, Config.BG_STEP_MIN_MS / 1000f, Config.BG_STEP_MAX_MS / 1000f, Config.PICTURE_FADE_FRAC);
        }
        if (show.step(dt, nextReady)) {
            curBmp = nextBmp;
            curAx = nextAx;
            curAy = nextAy;
            nextBmp = null;
            nextBmpIndex = -1;
        }
        if (nextBmp == null && !loadingNext && show.upcoming() >= 0) loadNext();
    }

    // ---------------------------------------------------------------- drawing

    /** Draws the slideshow filling w x h at the given brightness (0..1). Call only when {@link #ready()}. */
    static void draw(Canvas canvas, int w, int h, float gain) {
        if (!ready() || w <= 0 || h <= 0) return;
        int level = Math.max(0, Math.min(255, Math.round(gain * 255f)));
        if (level != filterLevel) {
            filterLevel = level;
            PAINT.setColorFilter(new LightingColorFilter(0xFF000000 | (level << 16) | (level << 8) | level, 0));
        }
        PAINT.setAlpha(255);
        drawOne(canvas, curBmp, w, h, curAx, curAy);
        if (show.fading() && nextBmp != null) {
            PAINT.setAlpha(Math.round(255f * show.mix()));
            drawOne(canvas, nextBmp, w, h, nextAx, nextAy);
            PAINT.setAlpha(255);
        }
    }

    private static void drawOne(Canvas canvas, Bitmap b, int w, int h, float ax, float ay) {
        PictureShow.crop(b.getWidth(), b.getHeight(), w, h, ax, ay, CROP);
        SRC.set(Math.round(CROP[0]), Math.round(CROP[1]), Math.round(CROP[2]), Math.round(CROP[3]));
        DST.set(0, 0, w, h);
        canvas.drawBitmap(b, SRC, DST, PAINT);
    }

    // ---------------------------------------------------------------- finding and loading pictures

    private static void scan() {
        scanning = true;
        final int gen = generation;
        IO.execute(() -> {
            final List<String> found = findFiles();
            MAIN.post(() -> {
                if (gen != generation) return;
                scanning = false;
                paths = found;
                show = new PictureShow(found.size(), RND);
                Runnable r = afterScan;
                afterScan = null;
                if (r != null) r.run();
            });
        });
    }

    /** Every image file under the Pictures folder (and its sub-folders), sorted by name. */
    private static List<String> findFiles() {
        List<String> out = new ArrayList<>();
        File root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
        walk(root, 0, out);
        if (out.isEmpty()) {
            // Files that no one has told Android about can't be listed some ways; ask its media index too.
            try (Cursor cur = appContext.getContentResolver().query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, new String[] { MediaStore.Images.Media.DATA },
                    MediaStore.Images.Media.DATA + " LIKE ?", new String[] { root.getAbsolutePath() + "/%" }, null)) {
                if (cur != null) {
                    while (cur.moveToNext() && out.size() < 5000) {
                        String p = cur.getString(0);
                        if (p != null && isImage(p) && new File(p).isFile()) out.add(p);
                    }
                }
            } catch (RuntimeException e) {
                // no access: no pictures
            }
        }
        Collections.sort(out);
        return out;
    }


    private static void walk(File dir, int depth, List<String> out) {
        File[] list = dir.listFiles();
        if (list == null || depth > 8) return;
        for (File f : list) {
            if (out.size() >= 5000) return;
            String name = f.getName();
            if (name.startsWith(".")) continue;                  // hidden files and folders (thumbnails and the like)
            if (f.isDirectory()) walk(f, depth + 1, out);
            else if (isImage(name)) out.add(f.getAbsolutePath());
        }
    }

    private static boolean isImage(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String e : EXTENSIONS) if (n.endsWith(e)) return true;
        return false;
    }

    private static void loadCurrent() {
        final int index = show.current();
        final int gen = generation;
        final String path = paths.get(index);
        loadingCur = true;
        IO.execute(() -> {
            final Bitmap b = decode(path, screenW, screenH);
            MAIN.post(() -> {
                if (gen != generation) return;
                loadingCur = false;
                if (b == null) {
                    dropBadPicture(index);
                } else {
                    curBmp = b;
                    curAx = PictureShow.randomAnchor(RND);
                    curAy = PictureShow.randomAnchor(RND);
                }
            });
        });
    }

    private static void loadNext() {
        final int index = show.upcoming();
        final int gen = generation;
        final String path = paths.get(index);
        loadingNext = true;
        IO.execute(() -> {
            final Bitmap b = decode(path, screenW, screenH);
            MAIN.post(() -> {
                if (gen != generation) return;
                loadingNext = false;
                if (b == null) {
                    dropBadPicture(index);
                } else if (show != null && show.upcoming() == index) {
                    nextBmp = b;
                    nextBmpIndex = index;
                    nextAx = PictureShow.randomAnchor(RND);      // a picture the screen's shape doesn't suit is lined up
                    nextAy = PictureShow.randomAnchor(RND);      // to a random side or corner each time it appears
                }
            });
        });
    }

    /** A file that can't be read is left out and the slideshow starts again from the rest. */
    private static void dropBadPicture(int index) {
        if (paths == null || index < 0 || index >= paths.size()) return;
        paths.remove(index);
        show = new PictureShow(paths.size(), RND);
        curBmp = nextBmp = null;
        nextBmpIndex = -1;
        loadingCur = loadingNext = false;
    }

    /** Reads a picture at about the screen's size (never much smaller), turned the right way up. */
    private static Bitmap decode(String path, int targetW, int targetH) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(path, o);
            if (b == null) return null;
            int degrees = 0;
            try {
                int orientation = new ExifInterface(path).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (orientation == ExifInterface.ORIENTATION_ROTATE_90) degrees = 90;
                else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) degrees = 180;
                else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) degrees = 270;
            } catch (java.io.IOException | RuntimeException e) {
                // no orientation information: leave it as it is
            }
            if (degrees != 0) {
                Matrix m = new Matrix();
                m.postRotate(degrees);
                Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
                if (r != b) b.recycle();
                b = r;
            }
            return b;
        } catch (OutOfMemoryError | RuntimeException e) {
            return null;
        }
    }
}
