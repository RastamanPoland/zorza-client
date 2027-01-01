package pl.zorza.mod;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Klawisz działający przy przytrzymaniu albo jako włącznik, zależnie od ustawienia „mode” dodatku. */
final class Hold {
    private final Addon addon;
    private boolean on;

    Hold(Addon addon) { this.addon = addon; }

    void tick() {
        KeyMapping key = addon.mapping();
        boolean pressed = false;
        while (key.consumeClick()) pressed = true;
        if (pressed && addon.opt("mode").v == 1) on = !on;
        if (!addon.on || addon.opt("mode").v == 0 || Minecraft.getInstance().player == null) on = false;
    }

    boolean active() {
        Minecraft mc = Minecraft.getInstance();
        return addon.on && addon.mapping() != null && mc.player != null && mc.gui.screen() == null && (addon.opt("mode").v == 1 ? on : addon.mapping().isDown());
    }
}
