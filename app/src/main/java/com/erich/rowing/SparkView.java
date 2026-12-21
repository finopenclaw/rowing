package com.erich.rowing;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;

/** Kleine Tempo-Kurve (letzte ~2 Minuten). */
public class SparkView extends View {

    private final ArrayList<Float> vals = new ArrayList<>();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SparkView(Context c) { super(c); init(); }
    public SparkView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(2.5f));
        line.setColor(0xFF0284C7);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void add(float v) {
        vals.add(v);
        if (vals.size() > 150) vals.remove(0);
        invalidate();
    }

    public void clear() { vals.clear(); invalidate(); }

    @Override protected void onDraw(Canvas canvas) {
        if (vals.size() < 2) return;
        float w = getWidth(), h = getHeight();
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (float v : vals) { min = Math.min(min, v); max = Math.max(max, v); }
        if (max - min < 1f) { max = min + 1f; }
        // Pace: kleiner = schneller -> invertieren, damit "schneller" oben ist
        Path p = new Path();
        float step = w / (float) (vals.size() - 1);
        for (int i = 0; i < vals.size(); i++) {
            float y = h - 4 - (1f - (vals.get(i) - min) / (max - min)) * (h - 8);
            float x = i * step;
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        Path area = new Path(p);
        area.lineTo(w, h); area.lineTo(0, h); area.close();
        fill.setShader(new LinearGradient(0, 0, 0, h, 0x3338BDF8, 0x0538BDF8, Shader.TileMode.CLAMP));
        canvas.drawPath(area, fill);
        canvas.drawPath(p, line);
    }
}
