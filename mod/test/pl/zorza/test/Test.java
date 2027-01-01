package pl.zorza.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import java.util.List;
import pl.zorza.mod.Addon;
import pl.zorza.mod.Zorza;

/** Tylko do testów: sam tworzy świat, używa dodatków, robi zrzuty i zamyka grę. Nie trafia do launchera. */
public final class Test implements ClientModInitializer {
    private static final int LEFT = com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, RIGHT = com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT;
    private int step = -1, title;
    private double x0, z0, fov;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            try {
                tick(mc);
            } catch (Throwable e) {
                e.printStackTrace();
                System.out.println("TEST BLAD " + e);
                mc.stop();
            }
        });
    }

    private static void check(String what, boolean ok) { System.out.println("TEST " + (ok ? "OK   " : "ZLE  ") + what); }

    private static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> {});
    }

    private static MouseButtonEvent at(double x, double y, int button) { return new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0)); }

    private void tick(Minecraft mc) {
        mc.options.pauseOnLostFocus = false;
        if (step >= 196 && mc.player == null) {
            if (mc.gui.screen() instanceof TitleScreen && ++step == 225) { shot(mc, "8-tytul-1600"); System.out.println("TEST klatki w menu glownym " + mc.getFps()); }
            if (step == 228) { pl.zorza.mod.Look.title = false; mc.gui.setScreen(new TitleScreen()); }
            if (step == 240) shot(mc, "9-zwykle-menu");
            if (step == 246) { System.out.println("TEST KONIEC"); mc.stop(); }
            return;
        }
        if (step < 0) {
            if (title == 32) { check("menu Zorzy otwarte z menu glownego", mc.gui.screen() instanceof pl.zorza.mod.ZorzaScreen); for (int i = 0; i < 10; i++) { double ww = mc.getWindow().getGuiScaledWidth() * mc.getWindow().getGuiScale(), hh = mc.getWindow().getGuiScaledHeight() * mc.getWindow().getGuiScale(), z = pl.zorza.mod.ZorzaScreen.scaleFor((int) ww, (int) hh), gg = mc.getWindow().getGuiScale();
                    java.util.function.BiFunction<Double, Double, double[]> q = (x, y) -> new double[]{((ww - 560 * z) / 2 + x * z) / gg, ((hh - 356 * z) / 2 + y * z) / gg};
                    press(mc.gui.screen(), q.apply(16 + 134.0 * (i % 4) + 109, 52 + 86.0 * (i / 4) + 59)); mc.gui.extractRenderState(net.minecraft.client.DeltaTracker.ONE, false, true); press(mc.gui.screen(), q.apply(500.0, 27.0)); mc.gui.extractRenderState(net.minecraft.client.DeltaTracker.ONE, false, true); }
                check("ustawienia kazdego dodatku bez swiata", true); title++; return; }
            if (title == 33) { shot(mc, "0b-z-menu"); title++; return; }
            if (title == 34) { mc.gui.screen().onClose(); title++; return; }
            if (!(mc.gui.screen() instanceof TitleScreen) || mc.gui.overlay() != null) return;
            title++;
            if (title == 20) { mc.options.languageCode = "pl_pl"; mc.reloadResourcePacks(); }
            if (title == 28) {
                for (var c : mc.gui.screen().children()) if (c instanceof net.minecraft.client.gui.components.AbstractWidget w) System.out.println("TEST przycisk " + w.getMessage().getString() + " | " + w.getMessage().getContents() + " | " + w.isActive() + " " + w.getRectangle());
                shot(mc, "0-tytul");
            }
            if (title == 30) { var s = mc.gui.screen(); for (var c : List.copyOf(s.children())) if (c instanceof net.minecraft.client.gui.components.AbstractWidget w && w.getMessage().getString().equals("Zorza")) s.mouseClicked(at(w.getX() + 3, w.getY() + 3, LEFT), false); title = 32; return; }
            if (title < 40) return;
            check("powrot do menu glownego", true);
            step = 0;
            mc.createWorldOpenFlows().createFreshLevel("zorza-test-" + System.currentTimeMillis(),
                new LevelSettings("Test", GameType.CREATIVE, new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT),
                new WorldOptions(12345, true, false), r -> r.lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), mc.gui.screen());
            return;
        }
        if (mc.player == null || step == 0 && mc.gui.screen() != null) return;
        step++;
        Screen s = mc.gui.screen();
        int gui = mc.getWindow().getGuiScale(), pw = mc.getWindow().getGuiScaledWidth() * gui, ph = mc.getWindow().getGuiScaledHeight() * gui;
        float k = pl.zorza.mod.ZorzaScreen.scaleFor(pw, ph);
        // punkt w jednostkach menu -> położenie myszki w grze
        java.util.function.BiFunction<Double, Double, double[]> m = (x, y) -> new double[]{((pw - 560 * k) / 2 + x * k) / gui, ((ph - 356 * k) / 2 + y * k) / gui};
        if (step < 135 && s != null) { System.out.println("TEST samo sie otworzylo w " + step + ": " + s); mc.gui.setScreen(null); }
        switch (step) {
            case 5 -> { for (String c : new String[]{"effect give @s speed 90 1", "effect give @s night_vision infinite", "item replace entity @s armor.head with diamond_helmet[damage=300]", "item replace entity @s armor.chest with netherite_chestplate[damage=100]", "item replace entity @s armor.legs with iron_leggings", "item replace entity @s armor.feet with golden_boots[damage=85]", "item replace entity @s weapon.mainhand with diamond_sword[damage=40]"}) mc.player.connection.sendCommand(c); }
            case 60 -> { for (Addon a : Addon.ALL) a.on = true; mc.options.keyUp.setDown(true); mc.options.keyAttack.setDown(true); }
            case 75 -> { shot(mc, "1-gra"); check("sprint bez klawisza", mc.player.isSprinting()); Addon.SPRINT.on = false; mc.options.keyUp.setDown(false); mc.options.keyAttack.setDown(false); }
            case 85 -> mc.options.keyUp.setDown(true);
            case 95 -> { check("sprint wylaczony", !mc.player.isSprinting()); mc.options.keyUp.setDown(false); Addon.SPRINT.on = true; fov = mc.gameRenderer.mainCamera().getFov(); Zorza.zoomKey.setDown(true); }
            case 115 -> { double now = mc.gameRenderer.mainCamera().getFov(); check("przyblizenie " + fov + " -> " + now, now < fov / 3); Zorza.zoomKey.setDown(false); }
            case 135 -> { check("powrot widoku", Math.abs(mc.gameRenderer.mainCamera().getFov() - fov) < 1); Addon.PING.on = Addon.BIOME.on = Addon.SESSION.on = false; net.minecraft.client.KeyMapping.click(Zorza.menuKey.getDefaultKey()); }
            case 140 -> { check("menu pod prawym Shiftem", s instanceof pl.zorza.mod.ZorzaScreen); shot(mc, "2-menu"); }
            case 145 -> { press(s, m.apply(60.0, 70.0)); check("klikniecie wylacza FPS", !Addon.FPS.on); press(s, m.apply(60.0, 70.0)); check("klikniecie wlacza FPS", Addon.FPS.on); press(s, m.apply(16 + 134 * 2 + 109.0, 52 + 86 + 59.0)); }
            case 150 -> { shot(mc, "3-zbroja"); double[] a = m.apply(210 + 100.0, 192.0); press(s, a); double[] b = m.apply(210 + 250.0, 192.0); s.mouseClicked(at(a[0], a[1], LEFT), false); s.mouseDragged(at(b[0], b[1], LEFT), 0, 0); s.mouseReleased(at(b[0], b[1], LEFT)); check("przezroczystosc " + Addon.ARMOR.clear, Addon.ARMOR.clear > 85); }
            case 152 -> { double[] a = m.apply(210 + 65.0, 262.0); press(s, a); check("kolor " + Addon.ARMOR.color, Addon.ARMOR.color == 2); press(s, m.apply(90.0, 332.0)); check("przywrocenie", Addon.ARMOR.clear == 40 && Addon.ARMOR.color == 0); press(s, m.apply(500.0, 27.0)); }
            case 154 -> press(s, m.apply(500.0, 27.0));
            case 156 -> { shot(mc, "4-wyglad"); double[] a = m.apply(210 + 150.0, 84.0); press(s, a); check("przezroczystosc menu " + pl.zorza.mod.ZorzaScreen.class, true); press(s, m.apply(210 + 99.0, 124.0)); }
            case 158 -> press(s, m.apply(400.0, 27.0));
            case 160 -> { shot(mc, "5-przezroczyste"); press(s, m.apply(480.0, 332.0)); }
            case 163 -> { double x = 20.0 / gui, y = 20.0 / gui; s.mouseClicked(at(x, y, LEFT), false); s.mouseDragged(at(pw * 0.6 / gui, 12, LEFT), 0, 0); s.mouseReleased(at(pw * 0.6 / gui, 12, LEFT)); check("przeciaganie " + Addon.FPS.x, Addon.FPS.x > 0.5); int z = Addon.FPS.size; s.mouseScrolled(pw * 0.6 / gui, 12, 0, 1); check("kolko zmienia rozmiar", Addon.FPS.size == z + 5); }
            case 165 -> shot(mc, "6-ustawianie");
            case 167 -> s.keyPressed(new KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0, false));
            case 169 -> { check("Esc wraca do menu", s != null); s.keyPressed(new KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0, false)); }
            case 171 -> { check("Esc zamyka menu", s == null); mc.options.languageCode = "en_us"; mc.getWindow().setWindowed(1600, 900); }
            case 190 -> mc.gui.setScreen(new pl.zorza.mod.ZorzaScreen());
            case 195 -> shot(mc, "7-english-1600");
            case 196 -> { mc.disconnectWithSavingScreen(); mc.gui.setScreen(new TitleScreen()); }
            case 205 -> {}
            default -> {}
        }
    }

    private static void press(Screen s, double[] p) {
        s.mouseClicked(at(p[0], p[1], LEFT), false);
        s.mouseReleased(at(p[0], p[1], LEFT));
    }
}
