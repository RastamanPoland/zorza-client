package pl.zorza.mod;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

import java.util.Locale;

/** Rozglądanie się: kamera obraca się sama, a postać patrzy dalej tam, gdzie patrzyła. */
public final class Freelook {
    static final Hold KEY = new Hold(Addon.FREELOOK);
    private static boolean active;
    private static float yaw, pitch;
    private static CameraType before;

    /** Hypixel zakazuje tej funkcji i karze za nią blokadą konta, więc tam się nie włącza. */
    static boolean banned() {
        var server = Minecraft.getInstance().getCurrentServer();
        if (server == null) return false;
        String host = server.ip.toLowerCase(Locale.ROOT).replaceAll(":\\d+$", "").replaceAll("\\.$", "");
        return host.equals("hypixel.net") || host.endsWith(".hypixel.net");
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        boolean want = KEY.active() && !banned();
        if (want == active) return;
        active = want;
        if (want) {
            yaw = mc.player.getYRot();
            pitch = mc.player.getXRot();
            before = mc.options.getCameraType();
            if (Addon.FREELOOK.opt("view").v == 0) mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        } else if (before != null) {
            mc.options.setCameraType(before);
            before = null;
        }
    }

    public static boolean active() { return active; }

    public static void turn(double dx, double dy) {
        yaw += (float) (dx * 0.15);
        pitch = Math.clamp(pitch + (float) (dy * 0.15) * (Addon.FREELOOK.opt("invert").on() ? -1 : 1), -90f, 90f);
    }

    public static float yaw() { return yaw; }
    public static float pitch() { return pitch; }
}
