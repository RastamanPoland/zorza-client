package pl.zorza.mod;

/** Wygląd wspólny dla menu i wszystkich dodatków. */
public final class Look {
    static final int[] COLORS = {0xFFF4F6FF, 0xFF3DDC97, 0xFF38BDF8, 0xFF9B7BFF, 0xFFF472B6, 0xFFFB7185, 0xFFFB923C, 0xFFFACC15};
    static final int TEXT = 0xFFF4F6FF, MUTED = 0xFF9AA3C7, DARK = 0xFF0A0D18;
    /** Przezroczystość menu w procentach: 0 = pełne tło, 90 = prawie niewidoczne. */
    static int clear = 15;
    static int accent = 1;
    static boolean smooth = true;
    /** Własne menu główne gry. */
    public static boolean title = true;

    /** Kolor tła dodatku: 0 to prawie czarny, reszta to przyciemnione kolory tekstu. */
    static int back(int i) { return i == 0 ? 0xFF0A0D18 : Pen.mix(COLORS[i], 0xFF0A0D18, 0.5); }

    static int accent() { return COLORS[accent]; }
    static void reset() {
        clear = 15;
        accent = 1;
        smooth = true;
        title = true;
    }
}
