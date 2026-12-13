package org.ungoogled.car;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.ungoogled.ui.MediaApps;
import org.ungoogled.ui.Vi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Shows Waze Mod's speedometer and upcoming alerts in Maps' foreground window. */
public final class PhoneSpeedLimit implements Application.ActivityLifecycleCallbacks {
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String ENABLED = "phone_speed_limit";
    private static final String POSITION = "phone_speed_limit_position";
    private static final String STYLE = "phone_speed_limit_style";
    private static final String SIZE = "phone_speed_limit_size";
    private static final String ALERT_RAIL = "phone_alert_rail";
    private static final String ALERT_SCALE = "phone_alert_scale";
    public static final String[] POSITION_LABELS = {"Top left", "Top right", "Bottom left", "Bottom right"};
    private static boolean installed;
    private Activity maps;
    private Session session;

    private PhoneSpeedLimit() { }

    public static boolean enabled(Context context) {
        return WazeModSource.preferences(context).getBoolean(ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        WazeModSource.preferences(context).edit().putBoolean(ENABLED, enabled).apply();
    }

    public static int position(Context context) {
        int value = WazeModSource.preferences(context).getInt(POSITION, 0);
        return value >= 0 && value < POSITION_LABELS.length ? value : 0;
    }

    public static void setPosition(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(POSITION, value).apply();
    }

    public static int style(Context context) {
        int value = WazeModSource.preferences(context).getInt(STYLE, OverlaySettings.STYLE_SIGNS);
        return value == OverlaySettings.STYLE_DIAL || value == OverlaySettings.STYLE_BADGE
                ? value : OverlaySettings.STYLE_SIGNS;
    }

    public static void setStyle(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(STYLE, value).apply();
    }

    public static int size(Context context) {
        int[] sizes = OverlaySettings.SCALES;
        int value = WazeModSource.preferences(context).getInt(SIZE, 100);
        return Math.max(sizes[0], Math.min(sizes[sizes.length - 1], value));
    }

    public static void setSize(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(SIZE, value).apply();
    }

    public static boolean alertRail(Context context) {
        return WazeModSource.preferences(context).getBoolean(ALERT_RAIL, true);
    }

    public static void setAlertRail(Context context, boolean enabled) {
        WazeModSource.preferences(context).edit().putBoolean(ALERT_RAIL, enabled).apply();
    }

    public static int alertScale(Context context) {
        return OverlaySettings.clampAlertScale(WazeModSource.preferences(context)
                .getInt(ALERT_SCALE, OverlaySettings.DEFAULT_ALERT_SCALE));
    }

    public static void setAlertScale(Context context, int value) {
        WazeModSource.preferences(context).edit().putInt(ALERT_SCALE, OverlaySettings.clampAlertScale(value)).apply();
    }

    public static void install(Context context) {
        if (installed) return;
        if (context.getApplicationContext() instanceof Application) {
            Application app = (Application) context.getApplicationContext();
            app.registerActivityLifecycleCallbacks(new PhoneSpeedLimit());
            installed = true;
        }
    }

    @Override public void onActivityResumed(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName()) || !enabled(activity)
                || activity.getWindowManager().getDefaultDisplay().getDisplayId() != Display.DEFAULT_DISPLAY) return;
        if (maps == activity) return;
        if (session != null) session.close();
        maps = activity;
        session = new Session(activity.getWindow().getDecorView());
    }

    @Override public void onActivityPaused(Activity activity) {
        if (activity != maps) return;
        session.close();
        session = null;
        maps = null;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public void onActivityDestroyed(Activity activity) { onActivityPaused(activity); }

    private static final class Session extends Drawable implements WazeModClient.Listener {
        private final View decor;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final WazeModClient client;
        private final WazeSpeedometer speedometer;
        private final Alerts alertsOverlay;
        private final boolean railStyle;
        private final int alertScale;
        private final int style, position, sizePercent;
        private final OverlayPlacement placement = new OverlayPlacement();
        private final Runnable reposition = this::layout;
        private boolean closed, showing, hasData;
        private Button openSource;
        private int limit, speed = -1;
        private boolean overspeed;
        private float drawDiameter, drawScale;
        private List<Rect> cards = Collections.emptyList();
        private List<WazeData.Alert> alerts = Collections.emptyList();

        Session(View decor) {
            this.decor = decor;
            Context context = decor.getContext();
            speedometer = new WazeSpeedometer(context.getAssets());
            alertsOverlay = new Alerts(new WazeOverlayIcons(context.getAssets()));
            railStyle = alertRail(context);
            alertScale = alertScale(context);
            style = style(context);
            position = position(context);
            sizePercent = size(context);
            client = new WazeModClient(context, this);
            main.post(reposition);
            client.connect();
        }

        @Override public void onData(WazeData data) {
            main.post(() -> {
                if (closed) return;
                int nextLimit = data == null ? 0 : data.limit;
                int nextSpeed = data == null ? -1 : data.speed;
                boolean nextOverspeed = data != null && data.overspeed;
                List<WazeData.Alert> nextAlerts = data == null ? Collections.emptyList()
                        : railStyle ? data.upcoming : data.upcomingList;
                boolean speedChanged = nextLimit != limit || nextSpeed != speed || nextOverspeed != overspeed;
                boolean alertsChanged = !alerts.equals(nextAlerts);
                // Waze can report zero before it has a fix. A signs-only overlay cannot show raw speed.
                boolean nextHasData = nextLimit >= 10 || !nextAlerts.isEmpty()
                        || (style != OverlaySettings.STYLE_SIGNS && nextSpeed > 0);
                boolean layoutChanged = hasData != nextHasData || alerts.size() != nextAlerts.size();
                if (!speedChanged && !alertsChanged && !layoutChanged) return;
                hasData = nextHasData;
                limit = nextLimit;
                speed = nextSpeed;
                overspeed = nextOverspeed;
                if (alertsChanged) alerts = nextAlerts;
                if (layoutChanged) layout();
                if (speedChanged) invalidateSelf();
                if (alertsChanged) alertsOverlay.invalidateSelf();
            });
        }

        @Override public void onAccessNeeded(Intent request) {
            // Use the permission row in Customization, without interrupting the map.
        }

        @Override public void onSourceChanged(String pkg) {
            main.post(() -> {
                if (closed) return;
                removeSourceButton();
                openSource = createSourceButton(pkg);
                layout();
            });
        }

        private Button createSourceButton(String pkg) {
            if (pkg == null || !(decor instanceof FrameLayout)) return null;
            Context context = decor.getContext();
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null) return null;
            Button button = new Button(context);
            button.setText(String.format(Vi.t("Open %s"), MediaApps.label(context, pkg)));
            button.setAllCaps(false);
            button.setSingleLine(true);
            button.setEllipsize(TextUtils.TruncateAt.END);
            button.setOnClickListener(v -> {
                try {
                    context.startActivity(launch);
                } catch (ActivityNotFoundException | SecurityException e) {
                    removeSourceButton();
                    layout();
                    Toast.makeText(context, Vi.t("Could not open the alert source"), Toast.LENGTH_SHORT).show();
                }
            });
            return button;
        }

        private void layout() {
            main.removeCallbacks(reposition);
            float density = decor.getResources().getDisplayMetrics().density;
            WindowInsets insets = decor.getRootWindowInsets();
            Rect viewport = new Rect(0, 0, decor.getWidth(), decor.getHeight());
            if (insets != null) {
                viewport.left += insets.getSystemWindowInsetLeft();
                viewport.top += insets.getSystemWindowInsetTop();
                viewport.right -= insets.getSystemWindowInsetRight();
                viewport.bottom -= insets.getSystemWindowInsetBottom();
            }
            int margin = Math.round(12 * density);
            boolean right = position == 1 || position == 3;
            boolean bottom = position >= 2;
            List<Rect> visibleCards = MapsViews.cards(decor, openSource);
            if (!cards.equals(visibleCards)) cards = visibleCards;
            Rect speedBounds = layoutSpeedometer(viewport, margin, density, right, bottom);
            alertsOverlay.layout(viewport, margin, density, !right, bottom, speedBounds);
            main.postDelayed(reposition, 250);
        }

        private Rect layoutSpeedometer(Rect viewport, int margin, float density, boolean right, boolean bottom) {
            if (viewport.isEmpty()) {
                hideSpeedometer();
                if (openSource != null) openSource.setVisibility(View.GONE);
                return null;
            }
            int diameter = Math.round(54 * density * sizePercent / 100f);
            int width = (int) Math.ceil(WazeSpeedometer.width(style, diameter));
            int height = (int) Math.ceil(WazeSpeedometer.height(style, diameter));
            float minimum = Math.min(1, 32 * density / diameter);
            int gap = Math.round(6 * density);
            int footerWidth = 0, footerHeight = 0;
            if (openSource != null && !hasData) {
                openSource.measure(View.MeasureSpec.makeMeasureSpec(viewport.width(), View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.UNSPECIFIED);
                if (openSource.getMeasuredHeight() + gap < viewport.height()) {
                    footerWidth = openSource.getMeasuredWidth();
                    footerHeight = openSource.getMeasuredHeight() + gap;
                }
            }
            Rect requested = anchor(viewport, margin, Math.max(width, footerWidth), height, right, bottom);
            if (bottom) requested.offset(0, -footerHeight);
            OverlayPlacement.Result result = placement.fit(viewport, requested, right, minimum, gap, cards,
                    null, footerWidth, footerHeight);
            if (result == null) {
                // Keep the speedometer visible at a smaller size when cards fill the viewport.
                int availableHeight = viewport.height() - footerHeight;
                float scale = Math.min(minimum, Math.min((float) viewport.width() / width,
                        (float) availableHeight / height));
                int fittedWidth = Math.max(footerWidth, Math.min(viewport.width(), (int) Math.ceil(width * scale)));
                int fittedHeight = Math.min(availableHeight, (int) Math.ceil(height * scale)) + footerHeight;
                int fittedMargin = Math.min(margin, Math.min(viewport.width() - fittedWidth,
                        viewport.height() - fittedHeight));
                result = new OverlayPlacement.Result(anchor(viewport, fittedMargin, fittedWidth, fittedHeight,
                        right, bottom), scale);
            }
            drawDiameter = diameter;
            drawScale = result.scale;
            int speedWidth = Math.min(result.bounds.width(), (int) Math.ceil(width * drawScale));
            int speedLeft = right ? result.bounds.right - speedWidth : result.bounds.left;
            Rect speedBounds = new Rect(speedLeft, result.bounds.top, speedLeft + speedWidth,
                    result.bounds.bottom - footerHeight);
            setBounds(speedBounds);
            if (!showing) decor.getOverlay().add(this);
            showing = true;
            placeSourceButton(result.bounds, footerWidth, footerHeight, gap, right);
            return speedBounds;
        }

        private void placeSourceButton(Rect bounds, int width, int height, int gap, boolean right) {
            if (openSource == null) return;
            if (height == 0) {
                openSource.setVisibility(View.GONE);
                return;
            }
            int left = (right ? bounds.right - width : bounds.left) - decor.getPaddingLeft();
            int top = bounds.bottom - height + gap - decor.getPaddingTop();
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) openSource.getLayoutParams();
            if (params == null || params.leftMargin != left || params.topMargin != top
                    || params.width != width || params.height != height - gap) {
                params = new FrameLayout.LayoutParams(width, height - gap, Gravity.TOP | Gravity.LEFT);
                params.leftMargin = left;
                params.topMargin = top;
                if (openSource.getParent() == null) ((FrameLayout) decor).addView(openSource, params);
                else openSource.setLayoutParams(params);
            }
            openSource.setVisibility(View.VISIBLE);
        }

        private void removeSourceButton() {
            if (openSource == null) return;
            if (openSource.getParent() == decor) ((FrameLayout) decor).removeView(openSource);
            openSource = null;
        }

        private static Rect anchor(Rect viewport, int margin, int width, int height, boolean right, boolean bottom) {
            int x = right ? viewport.right - margin - width : viewport.left + margin;
            int y = bottom ? viewport.bottom - margin - height : viewport.top + margin;
            return new Rect(x, y, x + width, y + height);
        }

        private void hideSpeedometer() {
            if (showing) decor.getOverlay().remove(this);
            showing = false;
        }

        void close() {
            closed = true;
            main.removeCallbacksAndMessages(null);
            client.close();
            hideSpeedometer();
            alertsOverlay.hide();
            removeSourceButton();
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            int saved = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.scale(drawScale, drawScale);
            speedometer.draw(canvas, 0, 0, drawDiameter, style, limit, speed, overspeed);
            canvas.restoreToCount(saved);
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

        private final class Alerts extends Drawable {
            private final WazeAlertRail renderer;
            private final OverlayPlacement placement = new OverlayPlacement();
            private List<Rect> obstacles = Collections.emptyList();
            private boolean attached;
            private float drawUnit;

            Alerts(WazeOverlayIcons icons) {
                renderer = new WazeAlertRail(icons::alert);
            }

            void layout(Rect viewport, int margin, float density, boolean right, boolean bottom, Rect speedBounds) {
                if (alerts.isEmpty() || viewport.isEmpty()) {
                    hide();
                    return;
                }
                float railHeight = railStyle ? WazeAlertRail.HEIGHT : WazeAlertRail.listHeight(alerts.size());
                float unit = Math.min(density * alertScale / 100f, viewport.height() * 0.65f / railHeight);
                int width = (int) Math.ceil(WazeAlertRail.WIDTH * unit);
                int height = (int) Math.ceil(railHeight * unit);
                List<Rect> occupied = new ArrayList<>(cards);
                if (speedBounds != null) occupied.add(speedBounds);
                if (!obstacles.equals(occupied)) obstacles = occupied;
                float minimum = Math.min(1, 0.6f * density / unit);
                OverlayPlacement.Result result = placement.fit(viewport,
                        anchor(viewport, margin, width, height, right, bottom), right, minimum, Math.round(6 * density), obstacles);
                if (result == null) {
                    hide();
                    return;
                }
                drawUnit = unit * result.scale;
                setBounds(result.bounds);
                if (!attached) decor.getOverlay().add(this);
                attached = true;
            }

            void hide() {
                if (attached) decor.getOverlay().remove(this);
                attached = false;
            }

            @Override public void draw(Canvas canvas) {
                if (alerts.isEmpty()) return;
                Rect bounds = getBounds();
                if (railStyle) renderer.draw(canvas, alerts, bounds.left, bounds.top, drawUnit);
                else renderer.drawList(canvas, alerts, bounds.left, bounds.top, drawUnit);
            }

            @Override public void setAlpha(int alpha) { }
            @Override public void setColorFilter(ColorFilter filter) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        }
    }
}
