package app.fckcensor.android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Логотип «f▒ckcensor», как в программе для ПК: буква «u» спрятана под «шумом» — мерцающими
 * точками, как спойлер в Telegram. Нажатие показывает и прячет букву.
 */
final class LogoView extends View {
    private static final String HEAD = "f", HIDDEN = "u", TAIL = "ckcensor";

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random();
    private float[] px, py, vx, vy, life, speed, rad;
    private long last;
    private boolean open;
    private final float density;

    LogoView(Context ctx, Typeface bold, int color) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        text.setTypeface(bold);
        text.setTextSize(40 * ctx.getResources().getDisplayMetrics().scaledDensity);
        text.setLetterSpacing(-0.05f);
        text.setColor(color);
        dot.setColor(color);
        setClickable(true);
    }

    @Override
    protected void onMeasure(int w, int h) {
        Paint.FontMetrics fm = text.getFontMetrics();
        int width = (int) Math.ceil(text.measureText(HEAD + HIDDEN + TAIL)) + 4;
        setMeasuredDimension(resolveSize(width, w), resolveSize((int) Math.ceil(fm.descent - fm.ascent), h));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP) {
            open = !open;
            invalidate();
        }
        return true;
    }

    private void spawn(int i, float w, float h) {
        px[i] = rnd.nextFloat() * w;
        py[i] = rnd.nextFloat() * h;
        vx[i] = (rnd.nextFloat() - 0.5f) * 14 * density;
        vy[i] = (rnd.nextFloat() - 0.5f) * 14 * density;
        life[i] = 0;
        speed[i] = 0.35f + rnd.nextFloat() * 0.9f;
        rad[i] = (0.45f + rnd.nextFloat() * 0.6f) * density;
    }

    @Override
    protected void onDraw(Canvas c) {
        float x0 = (getWidth() - text.measureText(HEAD + HIDDEN + TAIL)) / 2f;
        float base = -text.getFontMetrics().ascent;
        float headW = text.measureText(HEAD), hiddenW = text.measureText(HIDDEN);
        if (open) {
            c.drawText(HEAD + HIDDEN + TAIL, x0, base, text);
            return;
        }
        c.drawText(HEAD, x0, base, text);
        c.drawText(TAIL, x0 + headW + hiddenW, base, text);

        // шум на месте буквы: плотность как в программе для ПК
        float left = x0 + headW - 3 * density, w = hiddenW + 6 * density;
        float top = base + text.getFontMetrics().ascent * 0.72f, h = base - top + text.getFontMetrics().descent * 0.2f;
        int n = Math.max(12, Math.round((w / density) * (h / density) / 5));
        if (px == null || px.length != n) {
            px = new float[n]; py = new float[n]; vx = new float[n]; vy = new float[n];
            life = new float[n]; speed = new float[n]; rad = new float[n];
            for (int i = 0; i < n; i++) {
                spawn(i, w, h);
                life[i] = rnd.nextFloat();
            }
            last = System.nanoTime();
        }
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - last) / 1e9f);
        last = now;
        for (int i = 0; i < n; i++) {
            life[i] += dt * speed[i];
            if (life[i] >= 1) spawn(i, w, h);
            px[i] += vx[i] * dt;
            py[i] += vy[i] * dt;
            dot.setAlpha((int) (255 * Math.max(0, Math.sin(life[i] * Math.PI))));
            c.drawCircle(left + px[i], top + py[i], rad[i], dot);
        }
        postInvalidateOnAnimation();
    }
}
