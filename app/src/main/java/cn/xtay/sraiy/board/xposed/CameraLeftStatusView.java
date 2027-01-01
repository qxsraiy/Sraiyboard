package cn.xtay.sraiy.board.xposed;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.widget.TextView;
import org.json.JSONObject;
import java.util.List;

/**
 * Draws partner status text immediately left of the camera cutout.
 * Normal child View of PhoneStatusBarView (not a WindowManager overlay).
 * Color and vertical baseline follow the native status bar clock so text stays
 * black/white synchronized with the other status bar icons on ColorOS.
 */
public final class CameraLeftStatusView extends View {
    private static final String TAG = "SraiyCameraText";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String rawApp = "";
    private boolean screenOn = true;
    private String displayText = "";
    private volatile int textColor = Color.WHITE;
    private boolean attached = false;
    private boolean syncScheduled = false;
    private TextView clockView;
    private float cachedHoleLeftScreen = -1f;
    private int cachedOrientation = -1;

    /** Event-driven refresh (debounced to one runnable): no periodic polling / wakelocks. */
    private final Runnable syncRunnable = new Runnable() {
        @Override public void run() {
            syncScheduled = false;
            if (attached) syncWithStatusBar();
        }
    };

    /** Called from SystemUI hooks when clock color / visibility / alpha changes, or after Sraiy status update. */
    public void requestSync() {
        if (!attached || syncScheduled) return;
        syncScheduled = true;
        handler.post(syncRunnable);
    }

    public CameraLeftStatusView(Context context) {
        super(context);
        setWillNotDraw(false);
        setClickable(false);
        setLongClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.RIGHT);
        setTag("sraiy_camera_left_status");
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        textColor = night ? Color.WHITE : Color.BLACK;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        syncWithStatusBar();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        syncScheduled = false;
        handler.removeCallbacks(syncRunnable);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        requestSync();
        invalidate();
    }

    public void updateStatus(String json, boolean online, long lastUpdate) {
        if (json == null || json.length() > 8192) return;
        try {
            JSONObject o = new JSONObject(json);
            Object so = o.opt("screen_on");
            boolean on = true;
            if (so instanceof Boolean) on = (Boolean) so;
            else if (so instanceof Number) on = ((Number) so).intValue() != 0;
            else if (so instanceof String) {
                String s = ((String) so).trim().toLowerCase();
                on = !(s.equals("false") || s.equals("0") || s.equals("off"));
            }
            String app = o.optString("current_app", "").trim();
            rawApp = app;
            screenOn = on;
            rebuildText();
            postInvalidate();
        } catch (Throwable t) {
            Log.w(TAG, "updateStatus parse error: " + t);
        }
    }

    private void rebuildText() {
        if (!screenOn) { displayText = "息屏"; return; }
        if (rawApp.isEmpty()) { displayText = "亮屏"; return; }
        int count = rawApp.codePointCount(0, rawApp.length());
        if (count <= 4) { displayText = rawApp; return; }
        // > 4 个字：显示前 3 个字 + 三个点（ASCII ...）
        int end = rawApp.offsetByCodePoints(0, 3);
        displayText = rawApp.substring(0, end) + "...";
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    /** Find the native status bar clock (or a fallback status bar TextView) under PhoneStatusBarView. */
    private TextView findStatusClock() {
        ViewParent p = getParent();
        if (!(p instanceof ViewGroup)) return null;
        return findClockRecursive((ViewGroup) p, 0);
    }

    private TextView findClockRecursive(ViewGroup group, int depth) {
        if (group == null || depth > 8) return null;
        TextView fallback = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == null || child == this) continue;
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                String idName = "";
                try {
                    if (tv.getId() != View.NO_ID) idName = getResources().getResourceEntryName(tv.getId());
                } catch (Throwable ignored) { }
                CharSequence t = tv.getText();
                String text = t == null ? "" : t.toString();
                boolean looksClock = idName.toLowerCase().contains("clock") || text.matches(".*\\d{1,2}[:：]\\d{2}.*");
                boolean visible = tv.getVisibility() == VISIBLE && tv.getWidth() > 0 && tv.getHeight() > 0;
                if (looksClock && (visible || idName.toLowerCase().contains("clock"))) return tv;
                if (visible && text.length() > 0 && fallback == null) fallback = tv;
            }
            if (child instanceof ViewGroup) {
                TextView nested = findClockRecursive((ViewGroup) child, depth + 1);
                if (nested != null && nested.getVisibility() == VISIBLE) return nested;
            }
        }
        return fallback;
    }

    /** Effective alpha of a native view relative to our status bar parent (0 if hidden). */
    private float nativeEffectiveAlpha(View v) {
        if (v == null) return 0f;
        float a = 1f;
        ViewParent stop = getParent();
        View cur = v;
        int guard = 0;
        while (cur != null && guard++ < 32) {
            if (cur.getVisibility() != VISIBLE) return 0f;
            a *= cur.getAlpha();
            ViewParent p = cur.getParent();
            if (p == stop) {
                if (stop instanceof View) {
                    View pv = (View) stop;
                    if (pv.getVisibility() != VISIBLE) return 0f;
                    a *= pv.getAlpha();
                }
                break;
            }
            if (!(p instanceof View)) break;
            cur = (View) p;
        }
        return Math.max(0f, Math.min(1f, a));
    }

    /**
     * Follow the native status bar clock:
     *  - color = clock.getCurrentTextColor() (same black/white state as other status bar icons)
     *  - visibility/alpha = native status bar (e.g. clock) visibility, so immersive/fullscreen apps hide us too
     */
    private void syncWithStatusBar() {
        try {
            TextView clock = findStatusClock();
            if (clock != null) {
                clockView = clock;
                int c = clock.getCurrentTextColor();
                if (Color.alpha(c) != 0 && c != textColor) {
                    textColor = c;
                    postInvalidate();
                }
                float alpha = nativeEffectiveAlpha(clock);
                boolean show = alpha > 0.01f;
                int wantVis = show ? VISIBLE : INVISIBLE;
                if (getVisibility() != wantVis) setVisibility(wantVis);
                if (show && Math.abs(getAlpha() - alpha) > 0.02f) setAlpha(alpha);
            } else if (clockView == null) {
                boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
                int fallback = night ? Color.WHITE : Color.BLACK;
                if (fallback != textColor) { textColor = fallback; postInvalidate(); }
                if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
                if (getAlpha() < 0.99f) setAlpha(1f);
            }
        } catch (Throwable t) {
            Log.w(TAG, "syncWithStatusBar error: " + t);
        }
    }

    /** Left edge of the top camera cutout in this View's local coordinates; -1 if none. */
    private float cutoutLeftLocal() {
        int orientation;
        try { orientation = getResources().getConfiguration().orientation; } catch (Throwable t) { orientation = 0; }
        if (orientation != cachedOrientation) {
            cachedOrientation = orientation;
            cachedHoleLeftScreen = -1f;
        }
        DisplayCutout cutout = null;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Display display = getDisplay();
                if (display != null) cutout = display.getCutout();
            }
            if (cutout == null) {
                WindowInsets wi = getRootWindowInsets();
                if (wi != null) cutout = wi.getDisplayCutout();
            }
        } catch (Throwable ignored) { }
        Rect top = null;
        if (cutout != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) top = cutout.getBoundingRectTop();
                if ((top == null || top.isEmpty()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    List<Rect> rects = cutout.getBoundingRects();
                    for (Rect r : rects) {
                        if (r != null && r.width() > 0 && r.height() > 0 && r.top <= 20) { top = r; break; }
                    }
                }
            } catch (Throwable ignored) { }
        }
        if (top != null && !top.isEmpty() && top.width() > 0) {
            cachedHoleLeftScreen = top.left;
        } else if (cachedHoleLeftScreen <= 0f) {
            // Last-resort before any cutout has ever been reported: use portrait center estimate.
            int w = getResources().getDisplayMetrics().widthPixels;
            cachedHoleLeftScreen = w * 0.5f - dp(45f);
        }
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        return cachedHoleLeftScreen - loc[0];
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
        if (h <= 0) h = (int) dp(32);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (displayText.isEmpty()) return;
        int h = getHeight();
        if (h <= 0) return;

        // Ensure color/clock reference is fresh even if a native theme change happened between polls.
        syncWithStatusBar();

        float holeLeft = cutoutLeftLocal();
        float gap = dp(3f);
        float rightEdge;
        if (holeLeft > dp(12f)) {
            rightEdge = holeLeft - gap;
        } else {
            rightEdge = Math.min(getWidth() * 0.38f, dp(150f));
        }
        float maxWidth = rightEdge - dp(4f);
        if (maxWidth < dp(16f)) return;

        paint.setColor(textColor);
        float baseSize = sp(12f);
        paint.setTextSize(baseSize);
        float w = paint.measureText(displayText);
        float size = baseSize;
        while (w > maxWidth && size > sp(8f)) {
            size -= sp(0.5f);
            paint.setTextSize(size);
            w = paint.measureText(displayText);
        }
        if (w > maxWidth) maxWidth = Math.max(dp(2f), maxWidth);
        Paint.FontMetrics fm = paint.getFontMetrics();

        // Baseline exactly follows the native status bar clock baseline when available.
        float baseline = h / 2f - (fm.ascent + fm.descent) / 2f;
        TextView clock = clockView;
        if (clock == null) {
            clock = findStatusClock();
            clockView = clock;
        }
        if (clock != null && clock.getBaseline() > 0 && clock.getWidth() > 0) {
            try {
                int[] us = new int[2];
                int[] cs = new int[2];
                getLocationOnScreen(us);
                clock.getLocationOnScreen(cs);
                float candidate = (cs[1] - us[1]) + clock.getBaseline();
                if (candidate > 0f && candidate <= h + dp(8f)) baseline = candidate;
            } catch (Throwable ignored) { }
        }

        canvas.save();
        canvas.clipRect(0f, 0f, rightEdge, (float) h);
        canvas.drawText(displayText, rightEdge, baseline, paint);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        return false;
    }
}