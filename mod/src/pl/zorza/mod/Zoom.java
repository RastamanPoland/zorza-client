package pl.zorza.mod;

/** Płynne przybliżenie. */
public final class Zoom {
    static final Hold KEY = new Hold(Addon.ZOOM);
    private static double target = 4, now = 1;
    private static long last;

    public static boolean held() { return KEY.active(); }

    public static float apply(float fov) {
        long time = System.nanoTime();
        double passed = Math.min((time - last) / 1e9, 0.1);
        last = time;
        boolean held = held();
        if (!held) target = Addon.ZOOM.opt("extra").v;
        double goal = held ? target : 1;
        int soft = Addon.ZOOM.opt("speed").v;
        now = soft == 0 ? goal : now + (goal - now) * (1 - Math.exp(-passed * 900 / (soft + 15)));
        if (Math.abs(goal - now) < 0.005) now = goal;
        return (float) (fov / now);
    }

    /** Kółko myszy podczas przybliżenia zmienia jego siłę zamiast przedmiotu w ręce. */
    public static boolean scroll(double amount) {
        if (!held() || !Addon.ZOOM.opt("wheel").on()) return false;
        if (amount != 0) target = Math.clamp(target * (amount > 0 ? 1.25 : 0.8), 1.5, 40);
        return true;
    }

    /** Gra liczy obrót jako (czułość·0,6+0,2)³, więc odwracamy ten wzór, żeby obrót zwolnił tyle, ile wynosi przybliżenie. */
    public static double sensitivity(double value) {
        return now <= 1 || !Addon.ZOOM.opt("slow").on() ? value : ((value * 0.6 + 0.2) / Math.cbrt(now) - 0.2) / 0.6;
    }
}
