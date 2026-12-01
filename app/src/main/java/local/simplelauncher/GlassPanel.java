package local.simplelauncher;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

/** The glassy rounded panel behind the favourites: see-through, brighter at one corner, with a light edge and a soft sheen. */
final class GlassPanel {
    private GlassPanel() {}

    static Drawable create(float radius, int edgePx) {
        GradientDrawable body = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] { 0x40FFFFFF, 0x10FFFFFF, 0x20FFFFFF });
        body.setCornerRadius(radius);
        body.setStroke(edgePx, 0x70FFFFFF);

        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0x2AFFFFFF, 0x00FFFFFF });
        sheen.setCornerRadius(Math.max(0f, radius - edgePx));

        LayerDrawable glass = new LayerDrawable(new Drawable[] { body, sheen });
        glass.setLayerInset(1, edgePx, edgePx, edgePx, edgePx);
        return glass;
    }
}
