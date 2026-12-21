package com.erich.rowing;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Großer Fortschritts-Ring im Apple-Fitness-Stil. */
public class RingView extends View {

    private float progress = 0f;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public RingView(Context c) { super(c); init(); }
    public RingView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(dp(18));
        track.setColor(0xFFE5E5EA);
        track.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(dp(18));
        arc.setStrokeCap(Paint.Cap.ROUND);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void setProgress(float p) {
        float np = Math.max(0f, Math.min(1f, p));
        if (Math.abs(np - progress) > 0.002f) { progress = np; invalidate(); }
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        float pad = dp(12);
        rect.set((w - size) / 2 + pad, (h - size) / 2 + pad, (w + size) / 2 - pad, (h + size) / 2 - pad);
        canvas.drawArc(rect, 0, 360, false, track);
        if (progress > 0.001f) {
            arc.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    0xFF38BDF8, 0xFF0284C7, Shader.TileMode.CLAMP));
            canvas.drawArc(rect, -90, 360 * progress, false, arc);
        }
    }
}
