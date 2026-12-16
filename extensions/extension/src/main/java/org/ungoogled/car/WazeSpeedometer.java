package org.ungoogled.car;

import android.content.res.AssetManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

/** The speed-limit sign and speedometer styles shared by the phone and Android Auto. */
final class WazeSpeedometer {
    private final SpeedLimitSign sign;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final RectF tempRect = new RectF();
    private final Typeface digitFont;

    WazeSpeedometer(AssetManager assets) {
        sign = new SpeedLimitSign(assets);
        Typeface face = null;
        try {
            face = Typeface.createFromAsset(assets, "ungoogled/waze/fonts/JetBrainsMono-Bold.ttf");
        } catch (RuntimeException ignored) { }
        digitFont = face;
    }

    static float width(int style, float diameter) {
        switch (style) {
            case OverlaySettings.STYLE_SIGNS:
                return diameter;
            case PhoneSpeedLimit.STYLE_STACK_VERTICAL:
                return diameter;
            case PhoneSpeedLimit.STYLE_PILL_VERTICAL:
                return diameter * 1.10f;
            case PhoneSpeedLimit.STYLE_ARC_OVERLAP: {
                float dialR = diameter * 1.12f / 2f;
                float cutoutR = diameter * 0.68f / 2f + Math.max(2.5f, diameter * 0.05f);
                return dialR + Math.max(dialR, diameter * 1.12f * 0.44f + cutoutR);
            }
            case PhoneSpeedLimit.STYLE_PILL_HORIZONTAL:
                return diameter * 2.24f;
            case PhoneSpeedLimit.STYLE_CAP_COMPACT:
                return diameter * 1.18f;
            default:
                return Math.max(diameter, currentOffset(style, diameter) + currentDiameter(style, diameter));
        }
    }

    static float height(int style, float diameter) {
        switch (style) {
            case OverlaySettings.STYLE_BADGE:
                return Math.max(diameter, currentDiameter(style, diameter));
            case PhoneSpeedLimit.STYLE_STACK_VERTICAL:
                return diameter * 0.88f + diameter * 0.11f + diameter;
            case PhoneSpeedLimit.STYLE_PILL_VERTICAL:
                return diameter * 2.08f;
            case PhoneSpeedLimit.STYLE_ARC_OVERLAP: {
                float dialR = diameter * 1.12f / 2f;
                float cutoutR = diameter * 0.68f / 2f + Math.max(2.5f, diameter * 0.05f);
                return Math.max(dialR, diameter * 1.12f * 0.42f + cutoutR) + dialR;
            }
            case PhoneSpeedLimit.STYLE_PILL_HORIZONTAL:
                return diameter;
            case PhoneSpeedLimit.STYLE_CAP_COMPACT:
                return diameter * 1.18f + diameter * 0.37f * 0.55f;
            default:
                return diameter;
        }
    }

    private static float currentOffset(int style, float diameter) {
        return diameter * (style == OverlaySettings.STYLE_BADGE ? 0.76f : 1.08f);
    }

    private static float currentDiameter(int style, float diameter) {
        return style == OverlaySettings.STYLE_BADGE ? Math.max(30, diameter * 0.60f) : diameter;
    }

    void draw(Canvas canvas, float left, float top, float diameter, int style, int limit, int speed, boolean overspeed) {
        boolean over = limit >= 10 && speed > limit || overspeed;
        switch (style) {
            case PhoneSpeedLimit.STYLE_STACK_VERTICAL:
                drawStackVertical(canvas, left, top, diameter, limit, speed, over);
                return;
            case PhoneSpeedLimit.STYLE_PILL_VERTICAL:
                drawPillVertical(canvas, left, top, diameter, limit, speed, over);
                return;
            case PhoneSpeedLimit.STYLE_ARC_OVERLAP:
                drawArcOverlap(canvas, left, top, diameter, limit, speed, over);
                return;
            case PhoneSpeedLimit.STYLE_PILL_HORIZONTAL:
                drawPillHorizontal(canvas, left, top, diameter, limit, speed, over);
                return;
            case PhoneSpeedLimit.STYLE_CAP_COMPACT:
                drawCapCompact(canvas, left, top, diameter, limit, speed, over);
                return;
            default:
                break;
        }
        sign.draw(canvas, left, top, diameter, limit);
        if (style == OverlaySettings.STYLE_BADGE) {
            drawBadge(canvas, left + currentOffset(style, diameter), top, currentDiameter(style, diameter), speed, over);
        } else if (style == OverlaySettings.STYLE_DIAL) {
            drawDial(canvas, left + currentOffset(style, diameter), top, diameter, speed, limit, over, "Km/h", 0f);
        }
    }

    /** Style 2: a small pale badge with a dashed rim, blue, or red when too fast. */
    private void drawBadge(Canvas canvas, float left, float top, float diameter, int speed, boolean over) {
        float radius = diameter / 2, cx = left + radius, cy = top + radius;
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFE1E5E9);
        canvas.drawCircle(cx, cy, radius, paint);
        float stroke = Math.max(2, diameter * 0.035f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setPathEffect(new DashPathEffect(new float[]{Math.max(3, diameter * 0.10f), Math.max(2, diameter * 0.06f)}, 0));
        paint.setColor(over ? 0xFFFF3B30 : 0xFF168DE2);
        canvas.drawCircle(cx, cy, radius - stroke / 2, paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0);
        digits(diameter * 0.43f, speed);
        paint.setColor(over ? 0xFFFF3B30 : 0xFF17191D);
        centered(canvas, paint, speed >= 0 ? String.valueOf(speed) : "--", cx, cy);
    }

    /** Style 3: a dark dial, its arc filled up to the limit, cyan, or red when too fast. */
    private void drawDial(Canvas canvas, float left, float top, float diameter, int speed, int limit, boolean over,
                          String unitLabel, float textOffsetY) {
        float radius = diameter / 2, cx = left + radius, cy = top + radius;
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF171A22);
        canvas.drawCircle(cx, cy, radius, paint);
        float stroke = Math.max(3, diameter * 0.075f);
        RectF arc = new RectF(left + stroke / 2, top + stroke / 2, left + diameter - stroke / 2, top + diameter - stroke / 2);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFF303642);
        canvas.drawArc(arc, 135, 270, false, paint);
        float max = limit >= 10 ? limit : 160;
        float progress = Math.max(0, Math.min(1, speed / max));
        if (progress > 0) {
            paint.setColor(over ? 0xFFFF3B30 : 0xFF16D8E8);
            canvas.drawArc(arc, 135, 270 * progress, false, paint);
        }
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0);
        String value = speed >= 0 ? String.valueOf(speed) : "--";
        digits(diameter * 0.38f, speed);
        paint.setColor(over ? 0xFFFF6259 : Color.WHITE);
        centered(canvas, paint, value, cx, cy - diameter * 0.08f + textOffsetY);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(diameter * 0.12f);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(over ? 0xFFFF6259 : 0xFFD8DADF);
        centered(canvas, paint, unitLabel, cx, cy + diameter * 0.29f + textOffsetY);
    }

    /** Prototype A: speed-limit sign stacked directly above a Maps-styled speed circle. */
    private void drawStackVertical(Canvas canvas, float left, float top, float diameter, int limit, int speed, boolean over) {
        float signD = diameter * 0.88f;
        float gap = diameter * 0.11f;
        sign.draw(canvas, left + (diameter - signD) / 2f, top, signD, limit);

        float dialTop = top + signD + gap;
        float radius = diameter / 2f;
        float cx = left + radius;
        float cy = dialTop + radius;
        float stroke = Math.max(2f, diameter * 0.036f);
        paint.setPathEffect(null);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(over ? 0xFFB3261E : 0xFF0B0D10);
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(over ? 0xFFFF897D : 0xFF6A717D);
        canvas.drawCircle(cx, cy, radius - stroke / 2f, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0);
        digits(diameter * 0.42f, speed);
        paint.setColor(Color.WHITE);
        centered(canvas, paint, speed >= 0 ? String.valueOf(speed) : "--", cx, cy - diameter * 0.08f);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(diameter * 0.17f);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(0xFFD4D8DF);
        centered(canvas, paint, "km/h", cx, cy + diameter * 0.28f);
    }

    /** Prototype B: unified vertical capsule holding the sign above and speed below. */
    private void drawPillVertical(Canvas canvas, float left, float top, float diameter, int limit, int speed, boolean over) {
        float w = diameter * 1.10f;
        float h = diameter * 2.08f;
        float stroke = Math.max(2f, diameter * 0.033f);
        drawPillFrame(canvas, left, top, w, h, w / 2f, stroke, over);

        float signD = diameter * 0.85f;
        float signOffset = (w - signD) / 2f;
        sign.draw(canvas, left + signOffset, top + signOffset, signD, limit);

        float dividerY = top + w + diameter * 0.02f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, diameter * 0.02f));
        paint.setColor(0xFF2B3340);
        canvas.drawLine(left + w * 0.23f, dividerY, left + w * 0.77f, dividerY, paint);

        float cx = left + w / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0);
        digits(diameter * 0.44f, speed);
        paint.setColor(over ? 0xFFFF6B63 : Color.WHITE);
        centered(canvas, paint, speed >= 0 ? String.valueOf(speed) : "--", cx, top + h * 0.72f);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(diameter * 0.18f);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(over ? 0xFFFF9C96 : 0xFFA9B2C0);
        centered(canvas, paint, "km/h", cx, top + h * 0.88f);
    }

    /** Prototype C: arc speedometer with a cutout-separated speed-limit badge at top-right. */
    private void drawArcOverlap(Canvas canvas, float left, float top, float diameter, int limit, int speed, boolean over) {
        float dialD = diameter * 1.12f;
        float dialR = dialD / 2f;
        float signD = diameter * 0.68f;
        float signR = signD / 2f;
        float cutoutR = signR + Math.max(2.5f, diameter * 0.05f);
        float totalHeight = height(PhoneSpeedLimit.STYLE_ARC_OVERLAP, diameter);
        float dialTop = top + totalHeight - dialD;
        drawDial(canvas, left, dialTop, dialD, speed, limit, over, "km/h", 0f);

        float sx = left + dialR + dialD * 0.44f;
        float sy = dialTop + dialR - dialD * 0.42f;
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF0E1621);
        canvas.drawCircle(sx, sy, cutoutR, paint);
        sign.draw(canvas, sx - signR, sy - signR, signD, limit);
    }

    /** Prototype D: unified horizontal capsule (speed on left, limit on right). */
    private void drawPillHorizontal(Canvas canvas, float left, float top, float diameter, int limit, int speed, boolean over) {
        float h = diameter;
        float w = diameter * 2.24f;
        float stroke = Math.max(2f, diameter * 0.033f);
        drawPillFrame(canvas, left, top, w, h, h / 2f, stroke, over);

        float divX = left + w - h - diameter * 0.04f;
        float cx = left + (divX - left) / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0);
        digits(diameter * 0.43f, speed);
        paint.setColor(over ? 0xFFFF6B63 : Color.WHITE);
        centered(canvas, paint, speed >= 0 ? String.valueOf(speed) : "--", cx, top + h * 0.42f);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(diameter * 0.17f);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(over ? 0xFFFF9C96 : 0xFFA9B2C0);
        centered(canvas, paint, "km/h", cx, top + h * 0.76f);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, diameter * 0.02f));
        paint.setColor(0xFF2B3340);
        canvas.drawLine(divX, top + h * 0.22f, divX, top + h * 0.78f, paint);

        float signD = h * 0.78f;
        float signOffset = (h - signD) / 2f;
        sign.draw(canvas, left + w - h + signOffset, top + signOffset, signD, limit);
    }

    /** Prototype E: single compact arc dial with a red-rimmed limit cap on the top rim. */
    private void drawCapCompact(Canvas canvas, float left, float top, float diameter, int limit, int speed, boolean over) {
        float dialD = diameter * 1.18f;
        float capW = diameter * 0.78f;
        float capH = diameter * 0.37f;
        float capOverflowTop = capH * 0.55f;
        drawDial(canvas, left, top + capOverflowTop, dialD, speed, limit, over, "km/h", diameter * 0.04f);

        float cx = left + dialD / 2f;
        float stroke = Math.max(2.5f, diameter * 0.055f);
        tempRect.set(cx - capW / 2f, top + stroke / 2f, cx + capW / 2f, top + capH - stroke / 2f);
        float radius = (capH - stroke) / 2f;
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(tempRect, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(0xFFE6261F);
        canvas.drawRoundRect(tempRect, radius, radius, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(0);
        digits(capH * 0.62f, limit);
        paint.setColor(0xFF111317);
        centered(canvas, paint, limit >= 10 ? String.valueOf(limit) : "--", tempRect.centerX(), tempRect.centerY());
    }

    private void drawPillFrame(Canvas canvas, float left, float top, float width, float height, float cornerRadius,
                               float stroke, boolean over) {
        tempRect.set(left + stroke / 2f, top + stroke / 2f, left + width - stroke / 2f, top + height - stroke / 2f);
        float innerRadius = Math.max(0f, cornerRadius - stroke / 2f);
        paint.setPathEffect(null);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(over ? 0xF22C1316 : 0xF210141B);
        canvas.drawRoundRect(tempRect, innerRadius, innerRadius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(over ? 0xFFFF453A : 0xFF3A4556);
        canvas.drawRoundRect(tempRect, innerRadius, innerRadius, paint);
    }

    /** The digits' face (JetBrains Mono Bold, as Waze Mod's), at [size]; three digits a little smaller. */
    private void digits(float size, int value) {
        digits(value >= 100 ? size * 0.78f : size);
    }

    private void digits(float size) {
        paint.setTypeface(digitFont != null ? digitFont : Typeface.DEFAULT_BOLD);
        paint.setTextSize(size);
        paint.setTextScaleX(1f);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    static void centered(Canvas canvas, Paint paint, String text, float cx, float cy) {
        Paint.FontMetrics metrics = paint.getFontMetrics();
        canvas.drawText(text, cx, cy - (metrics.ascent + metrics.descent) / 2, paint);
    }
}
