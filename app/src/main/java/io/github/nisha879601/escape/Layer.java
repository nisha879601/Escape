package io.github.nisha879601.escape;

/** One region of space on the way out of the universe. */
final class Layer {

    static final int ASTEROID = 0, COMET = 1, MINE = 2, HOLE = 3, RIFT = 4;

    final String name;
    final String subtitle;
    final float start;      // distance in light-years where this layer begins
    final int top, bottom;  // background gradient
    final int accent;       // nebula / highlight colour
    final float spawnEvery; // seconds between hazards at the start of the layer
    final float speed;      // scroll speed in world units per second
    final int[] weights;    // chance of asteroid, comet, plasma mine, black hole, rift
    final float starLight;  // how bright the background stars are

    private Layer(String name, String subtitle, float start, int top, int bottom, int accent,
                  float spawnEvery, float speed, int[] weights, float starLight) {
        this.name = name;
        this.subtitle = subtitle;
        this.start = start;
        this.top = top;
        this.bottom = bottom;
        this.accent = accent;
        this.spawnEvery = spawnEvery;
        this.speed = speed;
        this.weights = weights;
        this.starLight = starLight;
    }

    static final Layer[] ALL = {
        new Layer("Home Orbit", "Leave the last safe harbour", 0f,
                0xFF050B1F, 0xFF0C2148, 0xFF3A7BFF, 1.05f, 300f, new int[]{10, 0, 0, 0, 0}, 1f),
        new Layer("Asteroid Sea", "Rocks older than the stars", 1500f,
                0xFF0A0A1A, 0xFF231B3A, 0xFF8C7BFF, 0.78f, 360f, new int[]{10, 3, 0, 0, 0}, 1f),
        new Layer("Crimson Nebula", "Plasma drifts in the red fog", 3500f,
                0xFF1A0510, 0xFF42102A, 0xFFFF3D6E, 0.72f, 420f, new int[]{6, 3, 5, 0, 0}, 0.9f),
        new Layer("Galactic Core", "Gravity bends every path", 6000f,
                0xFF140A00, 0xFF3D2106, 0xFFFFB347, 0.68f, 480f, new int[]{5, 3, 3, 3, 0}, 1f),
        new Layer("The Great Void", "Nothing out here but you", 9000f,
                0xFF000000, 0xFF07070F, 0xFF6EF0FF, 0.6f, 560f, new int[]{3, 6, 3, 2, 0}, 0.35f),
        new Layer("The Edge", "Reality is tearing apart", 12500f,
                0xFF0D001A, 0xFF26003F, 0xFFE040FB, 0.58f, 620f, new int[]{4, 4, 3, 2, 4}, 0.8f),
        new Layer("Beyond", "You escaped the universe", 16000f,
                0xFF001A14, 0xFF00402F, 0xFF5CFFC8, 0.52f, 680f, new int[]{4, 4, 4, 2, 4}, 1f),
    };

    /** Distance at which the player leaves the universe. */
    static final float EDGE = ALL[ALL.length - 1].start;

    static int indexFor(float distance) {
        int idx = 0;
        for (int i = 0; i < ALL.length; i++) {
            if (distance >= ALL[i].start) idx = i;
        }
        return idx;
    }
}
