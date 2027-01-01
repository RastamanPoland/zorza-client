package pl.zorza.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import static pl.zorza.mod.Zorza.t;

/** Skróty klawiszowe dodatków. */
public final class Binds {
    /** Wywoływane przy każdym naciśnięciu klawisza lub przycisku myszy podczas gry. */
    public static void press(InputConstants.Key key) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.gui.screen() != null || key == InputConstants.UNKNOWN) return;
        boolean changed = false;
        for (Addon a : Addon.ALL) {
            if (!a.key.equals(key)) continue;
            a.on = !a.on;
            changed = true;
            Note.show(a.name() + ": " + (a.on ? t("on", "włączone") : t("off", "wyłączone")));
        }
        if (changed) Config.save();
    }

    static InputConstants.Key get(Addon a, KeyMapping mapping) { return mapping == null ? a.key : InputConstants.getKey(mapping.saveString()); }

    static void set(Addon a, KeyMapping mapping, InputConstants.Key key) {
        if (mapping == null) {
            a.key = key;
            Config.save();
            return;
        }
        mapping.setKey(key);
        KeyMapping.resetMapping();
        Minecraft.getInstance().options.save();
    }

    static String label(InputConstants.Key key) { return key == InputConstants.UNKNOWN ? t("None", "Brak") : key.getDisplayName().getString(); }

    /** Nazwa innej czynności pod tym samym klawiszem albo null. */
    static String taken(Addon me, KeyMapping mine, InputConstants.Key key) {
        if (key == InputConstants.UNKNOWN) return null;
        for (KeyMapping k : Minecraft.getInstance().options.keyMappings)
            if (k != mine && k.matches(key)) return net.minecraft.network.chat.Component.translatable(k.getName()).getString();
        for (Addon a : Addon.ALL) if (a != me && a.key.equals(key)) return a.name();
        return null;
    }
}
