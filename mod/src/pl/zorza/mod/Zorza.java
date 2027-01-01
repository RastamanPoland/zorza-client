package pl.zorza.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

public final class Zorza implements ClientModInitializer {
    public static KeyMapping menuKey;
    public static KeyMapping zoomKey;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("zorza", "main"));
        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.zorza.menu", InputConstants.KEY_RSHIFT, category));
        zoomKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.zorza.zoom", InputConstants.KEY_C, category));
        Config.load();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            boolean open = false;
            while (menuKey.consumeClick()) open = true;
            if (open && mc.player != null && mc.gui.screen() == null) mc.gui.setScreen(new ZorzaScreen());
        });
    }

    /** Tekst w języku gry: polski albo angielski. */
    public static String t(String en, String pl) {
        return Minecraft.getInstance().options.languageCode.startsWith("pl") ? pl : en;
    }
}
