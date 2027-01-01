package pl.zorza.mod;

/** Krótki napis nad paskiem przedmiotów po użyciu skrótu. */
final class Note {
    private static String text = "";
    private static long until;

    static void show(String s) {
        if (!Look.NOTES.on()) return;
        text = s;
        until = System.nanoTime() + 1_600_000_000L;
    }

    static void paint(Pen p) {
        double left = (until - System.nanoTime()) / 1e9;
        if (left <= 0) return;
        double light = Math.min(1, left / 0.3);
        p.u = p.gui;
        float w = p.width(text, 10, true) + 20 * p.u, x = (p.width - w) / 2, y = p.height - 82 * p.u;
        p.round(x, y, w, 20 * p.u, 8 * p.u, Pen.alpha(0xE60A0D18, light));
        p.text(text, x + 10 * p.u, y + 10 * p.u, 10, true, Pen.alpha(Look.TEXT, light));
    }
}
