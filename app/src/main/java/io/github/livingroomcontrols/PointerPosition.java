package io.github.livingroomcontrols;

final class PointerPosition {
    private int width;
    private int height;
    private float x;
    private float y;

    void fit(int w, int h) {
        if (w <= 0 || h <= 0) return;
        x = width == 0 ? (w - 1) / 2f : x * w / width;
        y = height == 0 ? (h - 1) / 2f : y * h / height;
        width = w;
        height = h;
        move(0, 0, 0, 1, false);
    }

    void move(int horizontal, int vertical, int repeat, float speed) { move(horizontal, vertical, repeat, speed, false); }

    void move(int horizontal, int vertical, int repeat, float speed, boolean wrap) {
        float step = speed * (1f + Math.min(10, Math.max(0, repeat)) * 0.22f);
        x = update(x + horizontal * step, width, wrap);
        y = update(y + vertical * step, height, wrap);
    }

    private static float update(float value, int dimension, boolean wrap) {
        if (wrap && dimension > 0) return (value % dimension + dimension) % dimension;
        return Math.max(0, Math.min(Math.max(0, dimension - 1), value));
    }

    float x() { return x; }
    float y() { return y; }
    int width() { return width; }
    int height() { return height; }
}

