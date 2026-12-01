package local.simplelauncher;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** A screen's background when the picture slideshow is on: black, with the current picture drawn over it. */
final class PictureDrawable extends Drawable {
    private float gain = 0.125f;

    void setGain(float g) {
        gain = g;
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        canvas.save();
        canvas.translate(b.left, b.top);
        canvas.drawColor(0xFF000000);
        Pictures.draw(canvas, b.width(), b.height(), gain);
        canvas.restore();
    }

    @Override public void setAlpha(int alpha) { }

    @Override public void setColorFilter(ColorFilter colorFilter) { }

    @Override public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
