package io.github.livingroomcontrols;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class FrameSampling {
    private static final float[] RATES = {23.976f, 24f, 25f, 29.97f, 30f, 47.952f, 48f, 50f, 59.94f, 60f, 90f, 119.88f, 120f};

    static float framesPerSecond(String latency) {
        List<Long> deltas = new ArrayList<>();
        long previous = -1;
        String[] lines = latency.split("\\R");
        for (int index = 1; index < lines.length; index++) {
            String[] columns = lines[index].strip().split("\\s+");
            if (columns.length != 3) continue;
            try {
                long timestamp = Long.parseLong(columns[0]);
                if (timestamp <= 0 || timestamp == Long.MAX_VALUE) continue;
                long delta = timestamp - previous;
                if (previous >= 0 && delta >= 4_000_000L && delta <= 200_000_000L) deltas.add(delta);
                previous = timestamp;
            } catch (NumberFormatException ignored) {}
        }
        if (deltas.size() < 6) return Float.NaN;
        Collections.sort(deltas);
        int trim = deltas.size() / 10;
        double mean = 0;
        for (int i = trim; i < deltas.size() - trim; i++) mean += deltas.get(i);
        mean /= (deltas.size() - 2 * trim);
        float estimate = (float) (1_000_000_000d / mean);
        float best = RATES[0];
        for (float rate : RATES) if (Math.abs(estimate - rate) < Math.abs(estimate - best)) best = rate;
        return Math.abs(estimate - best) <= 1.1f ? best : Float.NaN;
    }

    static String quoted(String argument) { return "'" + argument.replace("'", "'\"'\"'") + "'"; }
}
