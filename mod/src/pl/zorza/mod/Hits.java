package pl.zorza.mod;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Licznik trafień: ciosy pod rząd i odległość ostatniego. */
public final class Hits {
    static int combo;
    static double reach;
    private static long last;

    public static void attack(Player player, Entity target) {
        reach = Math.sqrt(target.getBoundingBox().distanceToSqr(player.getEyePosition()));
        combo++;
        last = System.nanoTime();
    }

    static void tick(Player player) {
        if (player == null || player.hurtTime > 0 || System.nanoTime() - last > 3_000_000_000L) combo = 0;
    }
}
