package io.github.livingroomcontrols;

import android.hardware.display.DisplayManager;
import android.view.Display;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class DisplayModes {
    record Mode(int id, int width, int height, float refreshRate) {
        String label() { return String.format(java.util.Locale.ROOT, "%d × %d · %.3f Hz", width, height, refreshRate); }
        String adbPreference(int display) {
            return String.format(java.util.Locale.ROOT, "cmd display set-user-preferred-display-mode %d %d %.3f %d", width, height, refreshRate, display);
        }
    }

    static List<Mode> supported(Display display) {
        return Arrays.stream(display.getSupportedModes()).map(mode -> new Mode(mode.getModeId(), mode.getPhysicalWidth(),
                mode.getPhysicalHeight(), mode.getRefreshRate())).sorted(Comparator.comparingInt(Mode::width).thenComparing(Mode::height)
                .thenComparing(Mode::refreshRate)).collect(java.util.stream.Collectors.toList());
    }

    static Mode choose(List<Mode> modes, float fps, int width, int height, boolean changeResolution) {
        if (!Float.isFinite(fps) || fps <= 0 || fps > 240) throw new IllegalArgumentException("帧率应大于 0 且不超过 240");
        Mode best = null;
        double bestScore = Double.MAX_VALUE;
        for (Mode mode : modes) {
            if (!changeResolution && (mode.width() != width || mode.height() != height)) continue;
            int multiple = Math.max(1, Math.round(mode.refreshRate() / fps));
            double error = Math.abs(mode.refreshRate() / multiple - fps);
            if (error > .17) continue;
            double resolutionPenalty = mode.width() == width && mode.height() == height ? 0 : 1;
            double score = error * 100 + resolutionPenalty + multiple * .005;
            if (score < bestScore) {
                best = mode;
                bestScore = score;
            }
        }
        return best;
    }

    static Display primary(android.content.Context context) {
        Display display = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) throw new IllegalStateException("系统没有主显示屏");
        return display;
    }
}
