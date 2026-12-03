package io.github.livingroomcontrols;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;

final class PointerOverlay {
    private static final long REPEAT_DELAY_MS = 320;
    private static final long REPEAT_INTERVAL_MS = 60;
    private static final long HOLD_ANIMATION_START_MS = 200;
    private static final long SCROLL_MODE_HOLD_MS = 800;
    private static final long SWIPE_MS = 310;
    private static final long CLICK_FEEDBACK_MS = 450;
    private static final int GOLD = 0xFFFFC857;
    private static final int BLUE = 0xFF85C9FF;
    private static final int OUTLINE = 0xFF121C28;
    private final AccessibilityService service;
    private final WindowManager windows;
    private final PointerPosition position = new PointerPosition();
    private CursorView cursor;
    private long okDown = -1;
    private boolean scrolling;
    private DirectionHold directionHold;
    private GestureDescription pendingGesture;
    private Appearance appearance;
    private java.util.function.BiConsumer<Integer, Integer> destination;
    private final java.util.function.Consumer<String> adbInput;
    private final Runnable onVisibilityChanged;

    PointerOverlay(AccessibilityService service, java.util.function.Consumer<String> adbInput, Runnable onVisibilityChanged) {
        this.adbInput = adbInput;
        this.onVisibilityChanged = onVisibilityChanged;
        this.service = service;
        windows = service.getSystemService(WindowManager.class);
    }

    record Appearance(int size, int color, boolean arrow, boolean wrap, boolean reverseScroll) {
        Appearance {
            if (size < 4 || size > 45) throw new IllegalArgumentException("光标大小应为 4–45 dp");
        }
        static Appearance load(android.content.Context context) {
            var preferences = settings(context);
            return new Appearance(preferences.getInt("size", 12), preferences.getInt("color", 0xFF79E2C0),
                    preferences.getBoolean("arrow", false), preferences.getBoolean("wrap", false),
                    preferences.getBoolean("reverseScroll", false));
        }
        void save(android.content.Context context) {
            settings(context).edit().putInt("size", size).putInt("color", color).putBoolean("arrow", arrow)
                    .putBoolean("wrap", wrap).putBoolean("reverseScroll", reverseScroll).apply();
        }
        private static android.content.SharedPreferences settings(android.content.Context context) {
            return context.getSharedPreferences("pointer_appearance", android.content.Context.MODE_PRIVATE);
        }
    }

    enum ClickMode {
        AUTO("自动 · 优先无障碍"), ACCESSIBILITY("无障碍 · 不使用 ADB"), ADB("本机 ADB");
        final String label;

        ClickMode(String label) { this.label = label; }

        static ClickMode load(android.content.SharedPreferences preferences) {
            return switch (preferences.getString("pointerClickMode", "")) {
                case "ACCESSIBILITY" -> ACCESSIBILITY;
                case "ADB" -> ADB;
                case "AUTO" -> AUTO;
                default -> preferences.getBoolean("adbPointer", false) ? ADB : AUTO;
            };
        }
    }

    boolean visible() { return cursor != null; }
    void toggle() { if (visible()) close(); else open(); }

    void open() {
        if (visible()) return;
        appearance = Appearance.load(service);
        CursorView layer = new CursorView();
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP;
        windows.addView(layer, params);
        cursor = layer;
        onVisibilityChanged.run();
    }

    void pick(java.util.function.BiConsumer<Integer, Integer> selected) {
        open();
        stopDirectionHold();
        scrolling = false;
        destination = selected;
        cursor.invalidate();
    }

    void close() {
        if (cursor == null) return;
        stopDirectionHold();
        windows.removeView(cursor);
        cursor = null;
        destination = null;
        scrolling = false;
        okDown = -1;
        pendingGesture = null;
        onVisibilityChanged.run();
    }

    static boolean handles(int code) {
        return switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN -> true;
            default -> false;
        };
    }

    void input(KeyEvent event, int speed) {
        if (cursor == null) return;
        int code = event.getKeyCode();
        if (directionHold != null && directionHold.matches(event)
                && (event.getAction() == KeyEvent.ACTION_UP || event.isCanceled())) {
            stopDirectionHold();
        }
        if (event.isCanceled()) {
            okDown = -1;
            cursor.invalidate();
            return;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                okDown = event.getEventTime();
                cursor.invalidate();
            }
            if (event.getAction() == KeyEvent.ACTION_UP && okDown >= 0) {
                long elapsed = Math.max(0, event.getEventTime() - okDown);
                okDown = -1;
                if (destination != null) {
                    var consumer = destination;
                    close();
                    consumer.accept(Math.round(position.x()), Math.round(position.y()));
                    return;
                }
                if (elapsed < SCROLL_MODE_HOLD_MS) {
                    float x = position.x(), y = position.y();
                    cursor.showClick(x, y);
                    tap(x, y, 55);
                } else {
                    stopDirectionHold();
                    scrolling = !scrolling;
                    cursor.resetScrollFeedback();
                }
            }
            return;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) return;
        int dx = 0;
        int dy = 0;
        switch (code) {
            case KeyEvent.KEYCODE_BACK -> { close(); return; }
            case KeyEvent.KEYCODE_DPAD_LEFT -> dx = -1;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> dx = 1;
            case KeyEvent.KEYCODE_DPAD_UP -> dy = -1;
            case KeyEvent.KEYCODE_DPAD_DOWN -> dy = 1;
            case KeyEvent.KEYCODE_PAGE_UP -> { scroll(0, -1); return; }
            case KeyEvent.KEYCODE_PAGE_DOWN -> { scroll(0, 1); return; }
            default -> { return; }
        }
        if (event.getRepeatCount() != 0) return;
        if (scrolling) {
            scroll(dx, dy);
            return;
        }
        stopDirectionHold();
        move(dx, dy, 0, speed);
        directionHold = new DirectionHold(event.getDeviceId(), code, dx, dy, speed);
        cursor.postDelayed(directionHold, REPEAT_DELAY_MS);
    }

    private void move(int dx, int dy, int repeat, int speed) {
        position.move(dx, dy, repeat, speed, appearance.wrap());
        cursor.invalidate();
    }

    private void stopDirectionHold() {
        if (directionHold == null) return;
        cursor.removeCallbacks(directionHold);
        directionHold = null;
        cursor.invalidate();
    }

    private final class DirectionHold implements Runnable {
        private final int deviceId;
        private final int code;
        private final int dx;
        private final int dy;
        private final int speed;
        private int repeat;

        DirectionHold(int deviceId, int code, int dx, int dy, int speed) {
            this.deviceId = deviceId;
            this.code = code;
            this.dx = dx;
            this.dy = dy;
            this.speed = speed;
        }

        boolean matches(KeyEvent event) {
            return event.getDeviceId() == deviceId && event.getKeyCode() == code;
        }

        @Override public void run() {
            if (directionHold != this) return;
            move(dx, dy, ++repeat, speed);
            cursor.postDelayed(this, REPEAT_INTERVAL_MS);
        }
    }

    private void scroll(int dx, int dy) {
        cursor.showDirection(dx, dy);
        float distance = Math.min(position.width(), position.height()) * (appearance.reverseScroll() ? -.27f : .27f);
        float x = clamp(position.x(), position.width());
        float y = clamp(position.y(), position.height());
        float toX = clamp(x - dx * distance, position.width());
        float toY = clamp(y - dy * distance, position.height());
        if (toX == x && toY == y) {
            x = clamp(x + dx * distance, position.width());
            y = clamp(y + dy * distance, position.height());
        }
        if (toX == x && toY == y) return;
        if (gesture(x, y, toX, toY, SWIPE_MS) && !scrolling) cursor.showSwipe(x, y, toX, toY);
    }

    private static float clamp(float value, int dimension) {
        return Math.max(0, Math.min(Math.max(0, dimension - 1), value));
    }

    boolean tap(float x, float y, long duration) {
        pendingGesture = null;
        var settings = CustomActions.settings(service);
        ClickMode mode = ClickMode.load(settings);
        if (mode != ClickMode.ADB && AccessibilityPointer.click(service, Math.round(x), Math.round(y), duration >= 100)) return true;
        return inject(x, y, x, y, duration, mode, settings.getBoolean("adbAllowed", false));
    }

    boolean gesture(float x, float y, float endX, float endY, long duration) {
        var settings = CustomActions.settings(service);
        return inject(x, y, endX, endY, duration, ClickMode.load(settings), settings.getBoolean("adbAllowed", false));
    }

    private boolean inject(float x, float y, float endX, float endY, long duration, ClickMode mode, boolean adbAllowed) {
        pendingGesture = null;
        if (mode != ClickMode.ACCESSIBILITY && adbAllowed) {
            int sx = Math.round(x), sy = Math.round(y), ex = Math.round(endX), ey = Math.round(endY);
            if (sx == ex && sy == ey && duration < 100) adbInput.accept("input tap " + sx + " " + sy);
            else adbInput.accept("input swipe " + sx + " " + sy + " " + ex + " " + ey + " " + duration);
            return true;
        }
        Path path = new Path();
        path.moveTo(x, y);
        if (x != endX || y != endY) path.lineTo(endX, endY);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build();
        pendingGesture = gesture;
        boolean accepted = service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription completed) {
                if (pendingGesture == completed) pendingGesture = null;
            }

            @Override public void onCancelled(GestureDescription ignored) {
                if (pendingGesture != gesture) return;
                pendingGesture = null;
                showGestureFailure();
            }
        }, null);
        if (!accepted) {
            pendingGesture = null;
            if (cursor != null) showGestureFailure();
        }
        return accepted;
    }

    private void showGestureFailure() {
        PackageManager packages = service.getPackageManager();
        boolean supportsTouch = packages.hasSystemFeature(PackageManager.FEATURE_FAKETOUCH)
                || packages.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        String message = supportsTouch ? "系统未执行无障碍手势" : "电视系统未提供无障碍触摸";
        if (cursor != null) cursor.showFailure(message);
        else android.widget.Toast.makeText(service, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private final class CursorView extends View {
        private static final long SWIPE_FADE_MS = 230;
        private static final long DIRECTION_FEEDBACK_MS = 470;
        private static final long FAILURE_FEEDBACK_MS = 1450;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        private final Path chevron = new Path();
        private long clickAt = -1;
        private long swipeAt = -1;
        private long directionAt = -1;
        private long failureAt = -1;
        private String failureMessage;
        private int directionX;
        private int directionY;
        private float clickX;
        private float clickY;
        private float swipeX;
        private float swipeY;
        private float swipeEndX;
        private float swipeEndY;

        CursorView() {
            super(service);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            position.fit(width, height);
        }

        void showClick(float x, float y) {
            clickAt = SystemClock.uptimeMillis();
            failureAt = -1;
            clickX = x;
            clickY = y;
            invalidate();
        }

        void resetScrollFeedback() {
            directionAt = -1;
            failureAt = -1;
            swipeAt = -1;
            invalidate();
        }

        void showDirection(int dx, int dy) {
            directionAt = SystemClock.uptimeMillis();
            failureAt = -1;
            directionX = dx;
            directionY = dy;
            invalidate();
        }

        void showFailure(String message) {
            failureAt = SystemClock.uptimeMillis();
            failureMessage = message;
            swipeAt = -1;
            invalidate();
        }

        void showSwipe(float x, float y, float endX, float endY) {
            swipeAt = SystemClock.uptimeMillis();
            swipeX = x;
            swipeY = y;
            swipeEndX = endX;
            swipeEndY = endY;
            invalidate();
        }

        private void drawClick(Canvas canvas, float radius, float density, float progress) {
            float growth = 1 - (1 - progress) * (1 - progress);
            float ring = radius * (1.05f + 1.55f * growth);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(Color.BLACK);
            paint.setAlpha((int) (210 * (1 - progress)));
            paint.setStrokeWidth(Math.max(5 * density, radius / 3));
            canvas.drawCircle(clickX, clickY, ring, paint);
            paint.setColor(GOLD);
            paint.setAlpha((int) (255 * (1 - progress)));
            paint.setStrokeWidth(Math.max(2.5f * density, radius / 6));
            canvas.drawCircle(clickX, clickY, ring, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawHold(Canvas canvas, float x, float y, float ring, float density, long heldMs) {
            float progress = Math.min(1f, (heldMs - HOLD_ANIMATION_START_MS)
                    / (float) (SCROLL_MODE_HOLD_MS - HOLD_ANIMATION_START_MS));
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(OUTLINE);
            paint.setStrokeWidth(7 * density);
            canvas.drawCircle(x, y, ring, paint);
            paint.setColor(0xAAA6B5C5);
            paint.setStrokeWidth(2 * density);
            canvas.drawCircle(x, y, ring, paint);
            paint.setColor(progress >= 1 ? BLUE : GOLD);
            paint.setStrokeWidth(4.5f * density);
            canvas.drawArc(x - ring, y - ring, x + ring, y + ring, -90, progress * 360, false, paint);
            paint.setStyle(Paint.Style.FILL);
            if (heldMs < SCROLL_MODE_HOLD_MS) postInvalidateOnAnimation();
        }

        private void drawChevron(Canvas canvas, float x, float y, float dx, float dy,
                float size, float density, int color, int alpha) {
            chevron.rewind();
            chevron.moveTo(x - dx * size + dy * size, y - dy * size - dx * size);
            chevron.lineTo(x, y);
            chevron.lineTo(x - dx * size - dy * size, y - dy * size + dx * size);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(OUTLINE);
            paint.setAlpha(alpha);
            paint.setStrokeWidth(6 * density);
            canvas.drawPath(chevron, paint);
            paint.setColor(color);
            paint.setAlpha(alpha);
            paint.setStrokeWidth(2.5f * density);
            canvas.drawPath(chevron, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawScrollChevron(Canvas canvas, float x, float y, int dx, int dy,
                float offset, float density, float pulse) {
            float emphasis = dx == directionX && dy == directionY ? pulse : 0f;
            float distance = offset + 23 * density * emphasis;
            int color = emphasis > .12f ? Color.WHITE : BLUE;
            drawChevron(canvas, x + dx * distance, y + dy * distance, dx, dy,
                    (7 + 4 * emphasis) * density, density, color, (int) (175 + 80 * emphasis));
        }

        private void drawSwipe(Canvas canvas, float density, long age) {
            if (age >= SWIPE_MS + SWIPE_FADE_MS) return;
            float progress = Math.min(1f, age / (float) SWIPE_MS);
            float fade = 1f - Math.max(0f, (age - SWIPE_MS) / (float) SWIPE_FADE_MS);
            float dx = swipeEndX - swipeX;
            float dy = swipeEndY - swipeY;
            float distance = (float) Math.hypot(dx, dy);
            float x = swipeX + dx * progress;
            float y = swipeY + dy * progress;
            paint.setColor(OUTLINE);
            paint.setAlpha((int) (210 * fade));
            paint.setStrokeWidth(10 * density);
            canvas.drawLine(swipeX, swipeY, x, y, paint);
            paint.setColor(BLUE);
            paint.setAlpha((int) (215 * fade));
            paint.setStrokeWidth(4 * density);
            canvas.drawLine(swipeX, swipeY, x, y, paint);
            drawChevron(canvas, x, y, dx / distance, dy / distance, 8 * density, density, BLUE, (int) (255 * fade));
            postInvalidateOnAnimation();
        }

        private void drawFailure(Canvas canvas, float x, float y, float offset, float density) {
            paint.setTextSize(18 * density);
            float width = paint.measureText(failureMessage) + 24 * density;
            float height = 36 * density;
            float margin = 8 * density;
            float left = Math.max(margin, Math.min(x - width / 2, getWidth() - width - margin));
            float top = y - offset - height;
            if (top < margin) top = Math.min(y + offset, getHeight() - height - margin);
            float corner = 10 * density;
            paint.setColor(OUTLINE);
            paint.setAlpha(240);
            canvas.drawRoundRect(left, top, left + width, top + height, corner, corner, paint);
            paint.setColor(GOLD);
            paint.setStrokeWidth(1.5f * density);
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(left, top, left + width, top + height, corner, corner, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawText(failureMessage, left + 12 * density, top + (height - paint.ascent() - paint.descent()) / 2, paint);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float x = position.x();
            float y = position.y();
            float density = getResources().getDisplayMetrics().density;
            float size = appearance.size() * density;
            long now = SystemClock.uptimeMillis();
            long held = okDown >= 0 ? Math.max(0, now - okDown) : -1;
            float ring = Math.max(17 * density, size * 1.45f);
            if (swipeAt >= 0) drawSwipe(canvas, density, now - swipeAt);
            float progress = clickAt < 0 ? 1 : (now - clickAt) / (float) CLICK_FEEDBACK_MS;
            if (progress < 1) {
                drawClick(canvas, Math.max(size, 10 * density), density, progress);
                postInvalidateOnAnimation();
            }
            if (held >= HOLD_ANIMATION_START_MS) {
                drawHold(canvas, x, y, ring, density, held);
            } else if (held >= 0) {
                postInvalidateDelayed(HOLD_ANIMATION_START_MS - held);
            }
            if (scrolling) {
                float centerY = appearance.arrow() ? y + size : y;
                float offset = Math.max(29 * density, size * 1.85f);
                long age = now - directionAt;
                float pulse = 0f;
                if (directionAt >= 0 && age < DIRECTION_FEEDBACK_MS) {
                    pulse = age < 120 ? (float) Math.sin(age * Math.PI / 240)
                            : 1f - (age - 120) / (float) (DIRECTION_FEEDBACK_MS - 120);
                    postInvalidateOnAnimation();
                }
                drawScrollChevron(canvas, x, centerY, -1, 0, offset, density, pulse);
                drawScrollChevron(canvas, x, centerY, 1, 0, offset, density, pulse);
                drawScrollChevron(canvas, x, centerY, 0, -1, offset, density, pulse);
                drawScrollChevron(canvas, x, centerY, 0, 1, offset, density, pulse);
            } else if (held < 0 && directionHold != null && directionHold.repeat > 0) {
                float offset = Math.max(size, 9 * density) + 6 * density;
                for (int i = 0; i < 3; i++) {
                    float gap = offset + i * 7 * density;
                    drawChevron(canvas, x - directionHold.dx * gap, y - directionHold.dy * gap,
                            directionHold.dx, directionHold.dy, 4 * density, density, BLUE, 245 - i * 70);
                }
            }
            if (destination == null && held < 0 && failureAt >= 0 && now - failureAt < FAILURE_FEEDBACK_MS) {
                drawFailure(canvas, x, y, Math.max(ring, size * 2) + 24 * density, density);
                postInvalidateDelayed(failureAt + FAILURE_FEEDBACK_MS - now);
            }
            float radius = size * (okDown >= 0 ? .76f : 1 - Math.max(0, .22f - progress));
            int color = okDown >= 0 || progress < .30f ? GOLD
                    : destination != null || scrolling ? BLUE : appearance.color();
            if (appearance.arrow()) {
                arrow.rewind();
                arrow.moveTo(x, y);
                arrow.lineTo(x, y + radius * 2f);
                arrow.lineTo(x + radius * .55f, y + radius * 1.48f);
                arrow.lineTo(x + radius, y + radius * 2.1f);
                arrow.lineTo(x + radius * 1.22f, y + radius * 1.9f);
                arrow.lineTo(x + radius * .82f, y + radius * 1.32f);
                arrow.lineTo(x + radius * 1.62f, y + radius * 1.32f);
                arrow.close();
                paint.setColor(0xEE121C28);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(4);
                canvas.drawPath(arrow, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                canvas.drawPath(arrow, paint);
                return;
            }
            paint.setColor(0xE5121C28);
            canvas.drawCircle(x, y, radius + 3, paint);
            paint.setColor(color);
            canvas.drawCircle(x, y, radius, paint);
            paint.setColor(Color.BLACK);
            canvas.drawCircle(x, y, 3, paint);
        }
    }
}





