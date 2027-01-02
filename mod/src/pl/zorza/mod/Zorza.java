package pl.zorza.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenEntryStatus;
import net.minecraft.resources.Identifier;

public final class Zorza implements ClientModInitializer {
    /** Dla testu moda. */
    public static boolean snaps() { return Look.SNAP.on(); }
    public static KeyMapping menuKey, zoomKey, lookKey, wayKey;
    private static Boolean boxes;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("zorza", "main"));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.zorza.menu", InputConstants.KEY_RSHIFT, category));
        zoomKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.zorza.zoom", InputConstants.KEY_C, category));
        lookKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.zorza.freelook", InputConstants.KEY_LALT, category));
        wayKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.zorza.waypoints", InputConstants.KEY_B, category));
        Config.load();
        ClientTickEvents.END_CLIENT_TICK.register(Zorza::tick);
    }

    private static void tick(Minecraft mc) {
        boolean open = false, ways = false;
        while (menuKey.consumeClick()) open = true;
        while (wayKey.consumeClick()) ways = true;
        Zoom.KEY.tick();
        Freelook.KEY.tick();
        Freelook.tick();
        Hits.tick(mc.player);
        Ways.tick();
        Health.tick();
        LightGrid.tick();
        if (mc.level == null) {
            ServerLogo.clear();
            return;
        }
        hitboxes(mc);
        if (mc.player == null || mc.gui.screen() != null) return;
        if (open) mc.gui.setScreen(new ZorzaScreen());
        else if (ways) mc.gui.setScreen(ZorzaScreen.waypoints());
    }

    /** Hitboxy rysuje sama gra (F3+B), więc pilnujemy tylko, żeby oba przełączniki pokazywały to samo. */
    private static void hitboxes(Minecraft mc) {
        boolean game = mc.debugEntries.getStatus(DebugScreenEntries.ENTITY_HITBOXES) == DebugScreenEntryStatus.ALWAYS_ON;
        if (boxes != null && boxes != game) Addon.HITBOX.on = game;
        if (Addon.HITBOX.on != game) mc.debugEntries.setStatus(DebugScreenEntries.ENTITY_HITBOXES, Addon.HITBOX.on ? DebugScreenEntryStatus.ALWAYS_ON : DebugScreenEntryStatus.NEVER);
        boxes = Addon.HITBOX.on;
    }

    /** Tekst w języku gry: polski albo angielski. */
    public static String t(String en, String pl) {
        return Minecraft.getInstance().options.languageCode.startsWith("pl") ? pl : en;
    }
}
