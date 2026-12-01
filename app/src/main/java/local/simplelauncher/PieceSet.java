package local.simplelauncher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.List;

/**
 * Pictures of the views on a screen (the title, tiles and so on) and where each sits, for the screensaver to let fall.
 * Positions are in the coordinates of the root view, worked out from the views' layout positions, translations and
 * scrolling (not from getLocationInWindow, which would include the focus zoom that is drawn separately).
 */
final class PieceSet {
    private final View root;
    private final List<Bitmap> bitmaps = new ArrayList<>();
    private final List<float[]> where = new ArrayList<>();      // x, y, scale

    PieceSet(View root) {
        this.root = root;
    }

    /** Adds a picture of the view; returns its index, or -1 if the view is hidden or has no size. */
    int add(View v, float cornerRadius) {
        int w = v.getWidth(), h = v.getHeight();
        if (v.getVisibility() != View.VISIBLE || w <= 0 || h <= 0) return -1;
        Bitmap b;
        try {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return -1;                                  // that piece simply stays out of the show
        }
        Canvas c = new Canvas(b);
        if (cornerRadius > 0f) {
            Path clip = new Path();
            clip.addRoundRect(new RectF(0, 0, w, h), cornerRadius, cornerRadius, Path.Direction.CW);
            c.clipPath(clip);
        }
        v.draw(c);                                      // draws the view itself, without its scale
        float[] p = positionInRoot(v);
        bitmaps.add(b);
        where.add(new float[] { p[0], p[1], v.getScaleX() });
        return bitmaps.size() - 1;
    }

    float[] positionInRoot(View v) {
        float x = 0f, y = 0f;
        View cur = v;
        while (cur != root) {
            x += cur.getLeft() + cur.getTranslationX();
            y += cur.getTop() + cur.getTranslationY();
            ViewParent parent = cur.getParent();
            if (!(parent instanceof View)) break;
            View pv = (View) parent;
            x -= pv.getScrollX();
            y -= pv.getScrollY();
            cur = pv;
        }
        return new float[] { x, y };
    }

    Bitmap[] bitmaps() {
        return bitmaps.toArray(new Bitmap[0]);
    }

    float[] xs() { return column(0); }

    float[] ys() { return column(1); }

    float[] scales() { return column(2); }

    private float[] column(int k) {
        float[] out = new float[where.size()];
        for (int i = 0; i < out.length; i++) out[i] = where.get(i)[k];
        return out;
    }
}
