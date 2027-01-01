package pl.zorza.mod;

import net.minecraft.client.Minecraft;

/** Własna pora dnia. Dodatki pokazujące prawdziwą godzinę pytają przez „real”. */
public final class Daytime {
    private static boolean asking;

    public static long change(long ticks) {
        if (asking || !Addon.TIME.on || !Minecraft.getInstance().isSameThread()) return ticks;
        return Math.floorDiv(ticks, 24000L) * 24000 + Math.floorMod(Addon.TIME.opt("hour").v * 1000L - 6000, 24000L);
    }

    static long real() {
        asking = true;
        try {
            return Minecraft.getInstance().level.getOverworldClockTime();
        } finally {
            asking = false;
        }
    }
}
