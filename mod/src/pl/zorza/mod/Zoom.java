package pl.zorza.mod;

import net.minecraft.client.Minecraft;

/** Płynne przybliżenie po przytrzymaniu klawisza. */
public final class Zoom {
    private static final double START = 4;
    private static double target = START, now = 1;
    private static long last;

    public static boolean held() {
        return Addon.ZOOM.on && Zorza.zoomKey != null && Zorza.zoomKey.isDown() && Minecraft.getInstance().gui.screen() == null;
    }

    public static float apply(float fov) {
        long time = System.nanoTime();
        double passed = Math.min((time - last) / 1e9, 0.1);
        last = time;
        boolean held = held();
        if (!held) target = START;
        double goal = held ? target : 1;
        now += (goal - now) * (1 - Math.exp(-passed * 18));
        if (Math.abs(goal - now) < 0.005) now = goal;
        return (float) (fov / now);
    }

    /** Kółko myszy podczas przybliżenia zmienia jego siłę zamiast przedmiotu w ręce. */
    public static boolean scroll(double amount) {
        if (!held()) return false;
        if (amount != 0) target = Math.clamp(target * (amount > 0 ? 1.25 : 0.8), 1.5, 20);
        return true;
    }

    /** Gra liczy obrót jako (czułość·0,6+0,2)³, więc odwracamy ten wzór, żeby obrót zwolnił tyle, ile wynosi przybliżenie. */
    public static double sensitivity(double value) {
        return now <= 1 ? value : ((value * 0.6 + 0.2) / Math.cbrt(now) - 0.2) / 0.6;
    }
}
