package com.example.zombieevolution;

import net.minecraft.util.Mth;

// The Bloom Worm's dive: out of the ground, over, and head first back in. Measured as distance travelled,
// so the server, the renderer and the cutscene all put every part of the body in the same place
final class WormPath {
    static final float BODY = 136; // blocks from the back of the head to the tail
    private static final int STEPS = 128;

    private final float span, height, drop;
    private final float[] travelled = new float[STEPS + 1];

    // span is the distance across the ground, height the top of the arc, drop how much higher it lands
    WormPath(double span, float height, double drop) {
        this.drop = (float) drop;
        this.span = (float) Math.max(1, span);
        this.height = height;
        for (int i = 1; i <= STEPS; i++) {
            float u = i / (float) STEPS, last = (i - 1) / (float) STEPS;
            travelled[i] = travelled[i - 1] + (float) Math.hypot(this.span / STEPS, rise(u) - rise(last));
        }
    }

    private float rise(float u) {
        return 4 * height * u * (1 - u) + drop * u;
    }

    float length() {
        return travelled[STEPS];
    }

    // {across, up, direction across, direction up}. Before the start and past the end it runs on underground
    float[] at(float s) {
        float u;
        if (s <= 0) {
            u = 0;
        } else if (s >= length()) {
            u = 1;
        } else {
            int i = 1;
            while (travelled[i] < s) i++;
            u = (i - 1 + (s - travelled[i - 1]) / (travelled[i] - travelled[i - 1])) / STEPS;
        }
        float dx = span, dy = 4 * height * (1 - 2 * u) + drop, size = Mth.sqrt(dx * dx + dy * dy);
        dx /= size;
        dy /= size;
        float past = s <= 0 ? s : s >= length() ? s - length() : 0;
        return new float[] {span * u + dx * past, rise(u) + dy * past, dx, dy};
    }
}
