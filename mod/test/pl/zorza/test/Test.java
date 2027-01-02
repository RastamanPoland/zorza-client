package pl.zorza.test;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.sdl.SDLKeyboard;
import pl.zorza.mod.Addon;
import pl.zorza.mod.Binds;
import pl.zorza.mod.Freelook;
import pl.zorza.mod.ServerLogo;
import pl.zorza.mod.Ways;
import pl.zorza.mod.Zorza;
import pl.zorza.mod.ZorzaScreen;

import java.io.ByteArrayOutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

/** Tylko do testów: sam tworzy świat, używa dodatków, robi zrzuty i zamyka grę. Nie trafia do launchera. */
public final class Test implements ClientModInitializer {
    private static final boolean LEAKS = System.getenv("ZORZA_TEST_LEAKS") != null;
    private final List<Runnable> steps = new ArrayList<>();
    private final List<Integer> waits = new ArrayList<>();
    private final List<WeakReference<Object>> levels = new ArrayList<>(), screens = new ArrayList<>();
    private int next, wait, ready;
    private double fov;
    private float yaw;
    private static Minecraft mc;

    @Override
    public void onInitializeClient() {
        mc = Minecraft.getInstance();
        ClientTickEvents.END_CLIENT_TICK.register(m -> {
            mc = m;
            try {
                tick();
            } catch (Throwable e) {
                e.printStackTrace();
                System.out.println("TEST BLAD krok " + next + " " + e);
                m.stop();
            }
        });
    }

    private void tick() {
        mc.options.pauseOnLostFocus = false;
        if (ready < 25) {
            if (mc.gui.screen() instanceof TitleScreen && mc.gui.overlay() == null && ++ready == 2) {
                mc.options.languageCode = "pl_pl";
                mc.getLanguageManager().setSelected("pl_pl");
                mc.reloadResourcePacks();
            }
            if (ready == 25) plan();
            return;
        }
        if (wait-- > 0 || next >= steps.size()) return;
        wait = waits.get(next);
        steps.get(next++).run();
    }

    /** Krok i liczba tyknięć gry, które trzeba odczekać po nim. */
    private void then(int after, Runnable r) {
        steps.add(r);
        waits.add(after);
    }

    private void plan() {
        if (LEAKS) {
            leaks();
            return;
        }
        then(3, () -> {
            for (var c : mc.gui.screen().children()) if (c instanceof AbstractWidget w) System.out.println("TEST przycisk " + w.getMessage().getString());
            mc.getWindow().setWindowed(1600, 900);
        });
        then(12, () -> {});
        then(2, () -> {
            shot("00-tytul");
            for (var c : List.copyOf(mc.gui.screen().children())) if (c instanceof AbstractWidget w && w.getMessage().getString().equals("Zorza")) mc.gui.screen().mouseClicked(at(w.getX() + 3, w.getY() + 3, 1), false);
        });
        then(2, () -> check("menu z menu glownego", menu() != null));
        for (Addon a : Addon.ALL) {
            then(0, () -> click("tab:" + (a.visible ? "HUD" : "GAME")));
            then(0, () -> reach("gear:" + a.id));
            then(0, () -> { if (menu().where("back") == null) check("ustawienia bez swiata " + a.id, false); });
        }
        then(2, () -> { check("ustawienia kazdego dodatku bez swiata", true); mc.gui.screen().onClose(); });
        then(40, () -> world());
        then(4, () -> wake());
        then(50, () -> { Addon.TOASTS.on = true; Addon.HITBOX.opt("color").v = 0xFF3DDC97; cmd("time set noon", "effect give @s speed 90 1", "item replace entity @s armor.head with diamond_helmet[damage=300]", "item replace entity @s armor.chest with netherite_chestplate[damage=100]", "item replace entity @s weapon.mainhand with diamond_sword[damage=40]", "item replace entity @s hotbar.3 with arrow 17"); });
        then(10, () -> {
            for (Addon a : Addon.ALL) if (a.visible || a == Addon.HEARTS || a == Addon.LIGHTGRID || a == Addon.DAMAGE || a == Addon.CHATCOPY) a.on = true;
            fov = mc.gameRenderer.mainCamera().getFov();
            Zorza.zoomKey.setDown(true);
        });
        then(8, () -> {});
        then(20, () -> { check("przyblizenie " + fov + " -> " + mc.gameRenderer.mainCamera().getFov(), mc.gameRenderer.mainCamera().getFov() < fov / 3); Zorza.zoomKey.setDown(false); });
        then(10, () -> {
            check("powrot widoku", Math.abs(mc.gameRenderer.mainCamera().getFov() - fov) < 1);
            Addon.ZOOM.opt("mode").v = 1;
            tap(Zorza.zoomKey);
        });
        then(20, () -> { check("przyblizenie jednym nacisnieciem", mc.gameRenderer.mainCamera().getFov() < fov / 3); tap(Zorza.zoomKey); });
        then(3, () -> {
            check("drugie nacisniecie konczy " + fov + " -> " + mc.gameRenderer.mainCamera().getFov() + " wlaczone " + pl.zorza.mod.Zoom.held() + " fps " + mc.getFps(), Math.abs(mc.gameRenderer.mainCamera().getFov() - fov) < 1);
            Addon.ZOOM.opt("mode").v = 0;
            yaw = mc.player.getYRot();
            Zorza.lookKey.setDown(true);
        });
        then(4, () -> { check("freelook wlaczony", Freelook.active() && mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK); Freelook.turn(600, 100); });
        then(3, () -> {
            check("freelook: kamera " + mc.gameRenderer.mainCamera().yRot() + " postac " + mc.player.getYRot(), Math.abs(mc.gameRenderer.mainCamera().yRot() - yaw - 90) < 2 && Math.abs(mc.player.getYRot() - yaw) < 15);
            shot("01-freelook");
            Zorza.lookKey.setDown(false);
        });
        then(3, () -> { check("freelook: powrot", !Freelook.active() && mc.options.getCameraType() == CameraType.FIRST_PERSON);
            ServerData d = new ServerData("Serwer testowy", "hypixel.net", ServerData.Type.OTHER);
            d.setIconBytes(logo());
            ServerLogo.source = () -> d; });
        then(3, () -> shot("02-gra"));
        then(3, () -> tap(Zorza.menuKey));
        then(2, () -> { check("menu pod prawym Shiftem", menu() != null); check("menu wraca do ustawien dodatku", menu().where("back") != null); click("tab:GAME"); reach("gear:ownname"); });
        then(1, () -> { mc.gui.screen().onClose(); mc.gui.setScreen(new ZorzaScreen()); });
        then(2, () -> { check("menu pamieta dodatek", menu().where("back") != null); click("back"); });
        then(2, () -> {
            double[] a = menu().where("gear:ownname");
            check("powrot na to samo miejsce listy", a != null);
            mc.gui.screen().onClose();
            mc.gui.setScreen(new ZorzaScreen());
            frame();
            double[] b = menu().where("gear:ownname");
            check("menu pamieta przewiniecie", a != null && b != null && Math.abs(a[1] - b[1]) < 1 && menu().where("gear:zoom") == null);
            click("tab:HUD");
        });
        then(2, () -> { shot("03-menu"); });
        then(2, () -> { boolean was = Addon.FPS.on; click("card:fps"); check("karta przelacza", Addon.FPS.on != was); click("card:fps"); click("search"); check("pole czeka na litery", writing()); write("ping"); });
        then(2, () -> { check("szukanie", menu().where("card:tabping") != null && menu().where("card:fps") == null); shot("04-szukaj"); key(InputConstants.KEY_ESCAPE); click("tab:HUD"); });
        then(1, () -> { click("tab:LOOK"); click("next:menu"); });
        then(2, () -> { check("okienka", menu().where("window:hud") != null && menu().where("tab:HUD") == null); shot("35-okienka"); });
        then(2, () -> {
            boolean was = Addon.FPS.on; click("card:fps"); check("okienka: przelaczenie", Addon.FPS.on != was); click("card:fps");
            click("gear:zoom"); click("gear:fps"); check("okienka: ustawienia", menu().where("bind:fps") != null && menu().where("bind:zoom") != null);
            double[] a = menu().where("window:ways");
            var s = mc.gui.screen();
            s.mouseClicked(at(a[0], a[1], 1), false); s.mouseDragged(at(a[0] + 30, a[1] + 60, 1), 0, 0); s.mouseReleased(at(a[0] + 30, a[1] + 60, 1)); frame();
            double[] b = menu().where("window:ways");
            check("okienka: przesuwanie " + (b[0] - a[0]) + " " + (b[1] - a[1]), Math.abs(b[0] - a[0] - 30) < 1 && Math.abs(b[1] - a[1] - 60) < 1);
            click("window:close:ways"); check("okienka: zwijanie", menu().where("ways:add") == null);
        });
        then(2, () -> { shot("36-okienka-ustawienia"); click("window:close:ways"); mc.gui.screen().onClose(); mc.gui.setScreen(new ZorzaScreen()); });
        then(2, () -> { check("okienka pamietaja", menu().where("bind:fps") != null); click("gear:fps"); click("gear:zoom"); click("place"); });
        then(2, () -> { shot("37-okienka-ukladanie"); click("place:done"); click("ways:add"); });
        then(2, () -> { shot("38-okienka-waypoint"); click("way:delete"); click("way:delete"); });
        then(2, () -> { check("okienka: powrot", menu().where("window:hud") != null); click("opt:accent"); });
        then(2, () -> { shot("39-okienka-kolor"); click("done"); click("opt:menu"); });
        then(2, () -> { check("powrot do stylu Zorzy", menu().where("next:menu") != null); click("tab:HUD"); });
        then(2, () -> reach("gear:server"));
        then(2, () -> shot("05-serwer"));
        then(2, () -> reach("opt:color"));
        then(2, () -> { click("hex"); write("#FF8800"); });
        then(2, () -> { check("hex " + Integer.toHexString(Addon.SERVER.opt("color").v), Addon.SERVER.opt("color").v == 0xFFFF8800); shot("06-kolor"); key(InputConstants.KEY_ESCAPE); click("square"); });
        then(2, () -> { check("kwadrat koloru " + Integer.toHexString(Addon.SERVER.opt("color").v), Addon.SERVER.opt("color").v != 0xFFFF8800); click("color:2"); check("gotowy kolor", Addon.SERVER.opt("color").v == 0xFF38BDF8); click("done"); });
        then(2, () -> scrollTo("bind:server"));
        then(1, () -> click("bind:server"));
        then(2, () -> key(InputConstants.KEY_V));
        then(2, () -> { check("skrot zapisany " + Addon.SERVER.key.getName(), Addon.SERVER.key.getValue() == InputConstants.KEY_V); click("tab:GAME"); });
        then(2, () -> { shot("07-w-grze"); reach("gear:zoom"); });
        then(2, () -> { shot("08-przyblizenie"); click("bind:zoom"); });
        then(2, () -> key(InputConstants.KEY_G));
        then(2, () -> { check("klawisz przyblizenia", Zorza.zoomKey.matches(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_G))); click("bind:zoom"); });
        then(2, () -> key(InputConstants.KEY_C));
        then(2, () -> { click("tab:LOOK"); });
        then(2, () -> { shot("09-wyglad"); click("tab:WAYS"); });
        then(2, () -> click("ways:add"));
        then(2, () -> { click("way:name"); write("Dom na wzgórzu"); });
        then(2, () -> { key(InputConstants.KEY_RETURN); click("way:x"); write("" + (mc.player.getBlockX() + 12)); });
        then(2, () -> { key(InputConstants.KEY_RETURN); check("waypoint " + Ways.LIST.getFirst().name, Ways.LIST.getFirst().name.equals("Dom na wzgórzu") && Ways.LIST.getFirst().x == mc.player.getBlockX() + 12); click("way:icon:w_home"); });
        then(2, () -> { check("ikonka", Ways.LIST.getFirst().icon.equals("w_home")); shot("10-waypoint"); click("back"); Ways.add("Baza"); });
        then(2, () -> { shot("11-waypointy"); mc.gui.screen().onClose(); });
        then(4, () -> { mc.player.setYRot(-90); mc.player.setXRot(0); Addon.WAYPOINTS.opt("label").v = 1; });
        then(2, () -> shot("12-znacznik"));
        then(25, () -> { Addon.LIGHTGRID.on = true; mc.player.setXRot(35); cmd("execute at @s positioned ~4 ~ ~ run setblock ~ ~ ~ torch", "execute at @s run fill ~6 ~2 ~-5 ~10 ~2 ~-2 stone", "execute at @s run setblock ~2 ~-1 ~2 glass", "execute at @s run setblock ~2 ~ ~4 smooth_stone_slab"); });
        then(2, () -> {
            int[] n = new int[3];
            for (var c : pl.zorza.mod.LightGrid.cells) n[c.danger()]++;
            check("siatka jasnosci: bezpieczne " + n[0] + ", noca " + n[1] + ", zawsze " + n[2], n[0] > 20 && n[1] > 20);
            var me = mc.player.blockPosition();
            check("szklo i polplyta bez potworow", pl.zorza.mod.LightGrid.cells.stream().noneMatch(c -> c.x() == me.getX() + 2 && (c.z() == me.getZ() + 2 || c.z() == me.getZ() + 4)));
            check("zwykly blok obok z potworami", pl.zorza.mod.LightGrid.cells.stream().anyMatch(c -> c.x() == me.getX() + 2 && c.z() == me.getZ() + 3));
            shot("30-siatka");
            Addon.LIGHTGRID.on = false;
            cmd("execute at @s positioned ~4 ~ ~ run setblock ~ ~ ~ air", "execute at @s run fill ~6 ~2 ~-5 ~10 ~2 ~-2 air", "execute at @s run setblock ~2 ~-1 ~2 grass_block", "execute at @s run setblock ~2 ~ ~4 air");
        });
        then(6, () -> { mc.player.setXRot(70); });
        then(2, () -> shot("27-blok"));
        then(25, () -> { int i = 1; for (Addon a : Addon.ALL) if (a.visible) a.opt("skin").v = i++ % 9; Addon.COORDS.opt("rainbow").v = 1; mc.player.setXRot(20);
            cmd("execute at @s positioned ~3 ~ ~ run setblock ~ ~ ~ obsidian", "execute at @s run summon wolf ~2 ~ ~4 {NoAI:1b}"); });
        then(2, () -> { shot("28-chmurki"); Addon.TARGET.opt("skin").v = 0; Addon.TARGET.opt("lines").v = 1; });
        then(2, () -> { shot("31-blok-1"); Addon.TARGET.opt("lines").v = 2; });
        then(2, () -> shot("32-blok-2"));
        then(12, () -> cmd("execute at @s positioned ~3 ~ ~ run setblock ~ ~ ~ air", "execute at @s run summon cow ~4 ~ ~ {NoAI:1b}"));
        then(2, () -> { shot("33-krowa-2"); Addon.TARGET.opt("lines").v = 1; });
        then(2, () -> { shot("34-krowa-1"); Addon.TARGET.opt("lines").v = 0; });
        then(2, () -> { shot("29-krowa"); for (Addon a : Addon.ALL) if (a.visible) { a.opt("skin").v = 0; a.opt("rainbow").v = 0; } cmd("kill @e[type=cow]", "kill @e[type=wolf]"); });
        then(20, () -> mc.player.setXRot(0));
        then(2, () -> { mc.player.setYRot(-142); Addon.COMPASS.opt("style").v = 1; });
        then(2, () -> { shot("25-tarcza"); Addon.COMPASS.opt("style").v = 2; });
        then(2, () -> { shot("26-plakietka"); mc.player.setYRot(-90); Addon.COMPASS.opt("style").v = 0; });
        then(3, () -> { boolean was = Addon.SERVER.on; Binds.press(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_V)); check("skrot przelacza w grze", Addon.SERVER.on != was); });
        then(3, () -> { shot("13-napis"); mc.gui.setScreen(new ZorzaScreen()); });
        then(2, () -> { for (Addon a : Addon.ALL) a.on = a == Addon.FPS || a == Addon.COORDS || a == Addon.KEYS || !a.visible && (a == Addon.ZOOM || a == Addon.WAYPOINTS || a == Addon.HITBOX || a == Addon.TIME || a == Addon.CROSSHAIR || a == Addon.OUTLINE || a == Addon.RAIN || a == Addon.PUMPKIN || a == Addon.CHATTIME || a == Addon.OWNNAME || a == Addon.TOASTS || a == Addon.BOSS || a == Addon.TABPING); Addon.TIME.opt("hour").v = 18; click("place"); });
        then(2, () -> {
            double g = mc.getWindow().getGuiScale(), to = mc.getWindow().getGuiScaledWidth() / 2.0;
            var s = mc.gui.screen();
            s.mouseClicked(at(40 / g, 40 / g, 1), false);
            s.mouseDragged(at(to, 60, 1), 0, 0);
            double[] c0 = menu().corner();
            // celujemy 5 jednostek obok środka ekranu: magnes ma dociągnąć dokładnie na środek
            double wide = (c0[0] - Addon.FPS.x * to * 2) / (1 - Addon.FPS.x);
            s.mouseDragged(at(to - wide / 2 + 40 / g - Math.round(0.008 * (to * 2 - wide)) + 5, 60, 1), 0, 0);
            check("magnes dociaga na srodek " + Addon.FPS.x, Math.abs(Addon.FPS.x - 0.5) < 0.0005);
            s.mouseReleased(at(to, 60, 1));
            click("place:at:1:0");
            check("gora na srodku " + Addon.FPS.x + " " + Addon.FPS.y, Math.abs(Addon.FPS.x - 0.5) < 0.0005 && Addon.FPS.y < 0.03);
            click("place:at:0:0");
            check("zajete miejsce omija " + Addon.FPS.x + " " + Addon.FPS.y, Addon.FPS.x < 0.02 && Addon.FPS.y < 0.3);
            click("place:at:2:2");
            check("prawy dolny rog", Addon.FPS.x > 0.98 && Addon.FPS.y > 0.9);
            click("place:center:x");
            click("place:center:y");
            check("srodkowanie", Addon.FPS.x == 0.5 && Addon.FPS.y == 0.5);
            click("place:undo"); click("place:undo"); click("place:undo"); click("place:undo"); click("place:undo");
            click("place:snap"); check("magnes wylaczony", !pl.zorza.mod.Zorza.snaps()); click("place:snap");
        });
        then(2, () -> { double x = Addon.FPS.x; key(InputConstants.KEY_RIGHT); check("strzalka", Addon.FPS.x > x); shot("15-ukladanie");
            double[] c = menu().where("place:card");
            check("karta przy dodatku", c != null);
            int before = Addon.FPS.opt("size").v;
            double[] r = menu().corner();
            mc.gui.screen().mouseClicked(at(r[0], r[1], 1), false);
            mc.gui.screen().mouseDragged(at(r[0] + 40, r[1] + 15, 1), 0, 0);
            double[] r2 = menu().corner();
            int bigger = Addon.FPS.opt("size").v;
            mc.gui.screen().mouseReleased(at(r[0] + 40, r[1] + 15, 1));
            check("ciagniecie za rog powieksza " + before + " -> " + bigger + ", rog przesuniety o " + Math.round(r2[0] - r[0]) + " " + Math.round(r2[1] - r[1]), bigger > before && Math.abs(r2[0] - r[0] - 40) < 6 && Math.abs(r2[1] - r[1] - 15) < 6);
            click("place:undo");
            check("cofniecie wielkosci", Addon.FPS.opt("size").v == before);
            click("place:undo"); click("place:undo"); check("cofnij " + Addon.FPS.x, Addon.FPS.x < 0.1); });
        then(2, () -> { click("place:done"); key(InputConstants.KEY_ESCAPE); check("Esc zamyka", mc.gui.screen() == null && !writing()); });
        then(2, () -> {
            mc.gui.hud.getChat().addClientSystemMessage(net.minecraft.network.chat.Component.literal("§aPierwsza wiadomość do skopiowania, na tyle długa, żeby zajęła na czacie więcej niż jeden wiersz tekstu"));
            mc.gui.hud.getChat().addClientSystemMessage(net.minecraft.network.chat.Component.literal("Druga wiadomość"));
            Addon.CHATCOPY.on = true;
            mc.gui.setScreen(new net.minecraft.client.gui.screens.ChatScreen("", false));
        });
        then(3, () -> {
            List<String> got = new ArrayList<>();
            var clipboard = pl.zorza.mod.ChatCopy.out;
            pl.zorza.mod.ChatCopy.out = got::add;
            double y = mc.getWindow().getGuiScaledHeight() - 44;
            mc.gui.screen().mouseClicked(at(30, y, 1), false);
            mc.gui.screen().mouseClicked(at(30, y - 18, 3), false);
            mc.gui.screen().mouseClicked(at(mc.getWindow().getGuiScaledWidth() - 5, 5, 1), false);
            pl.zorza.mod.ChatCopy.out = clipboard;
            check("kopiowanie z czatu " + got, got.size() == 2 && got.get(0).equals("Druga wiadomość") && got.get(1).startsWith("Pierwsza wiadomość") && got.get(1).endsWith("wiersz tekstu"));
            org.lwjgl.sdl.SDLMouse.SDL_WarpMouseInWindow(mc.getWindow().handle(), 120, mc.getWindow().getScreenHeight() - (float) (62 * mc.getWindow().getGuiScale()));
        });
        then(4, () -> { shot("21-czat"); mc.gui.setScreen(null); });
        then(30, () -> { cmd("weather rain", "execute at @s run summon cow ~4 ~ ~ {NoAI:1b}", "scoreboard objectives add a dummy", "scoreboard objectives setdisplay list a", "execute at @s run summon wither ~20 ~ ~ {NoAI:1b}", "item replace entity @s armor.head with carved_pumpkin", "say test"); mc.options.setCameraType(CameraType.THIRD_PERSON_BACK); });
        then(2, () -> { check("hitboxy", mc.debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES)); check("dodatki widoczne przy hitboxach", Addon.shown()); shot("16-hitboxy"); mc.options.setCameraType(CameraType.FIRST_PERSON); mc.options.keyPlayerList.setDown(true); });
        then(4, () -> {});
        then(2, () -> { shot("17-dynia-deszcz"); mc.options.keyPlayerList.setDown(false); Addon.HITBOX.on = false; });
        then(30, () -> {
            Addon.PUMPKIN.on = Addon.WAYPOINTS.on = false; Addon.DAMAGE.on = Addon.HEARTS.on = true;
            mc.player.setYRot(-90); mc.player.setXRot(10);
            cmd("item replace entity @s armor.head with air", "kill @e[type=!player]", "execute at @s run summon cow ~4 ~ ~ {NoAI:1b,Health:7f}", "execute at @s run summon iron_golem ~7 ~ ~2 {NoAI:1b}", "execute at @s run summon zombie ~5 ~ ~-3 {NoAI:1b,Health:13f}");
        });
        then(6, () -> cmd("damage @e[type=cow,limit=1,sort=nearest] 3 minecraft:player_attack by @p", "damage @e[type=zombie,limit=1,sort=nearest] 2 minecraft:generic"));
        then(4, () -> {
            check("liczby obrazen: " + pl.zorza.mod.Health.POPS.stream().map(a -> "" + a.amount()).toList(), pl.zorza.mod.Health.POPS.size() == 1 && pl.zorza.mod.Health.POPS.getFirst().amount() == 3);
            shot("22-serca"); Addon.HEARTS.opt("style").v = 1;
        });
        then(4, () -> { shot("23-liczba"); Addon.HEARTS.opt("style").v = 2; });
        then(4, () -> { shot("24-pasek"); Addon.DAMAGE.on = Addon.HEARTS.on = false; Addon.WAYPOINTS.on = true; });
        then(4, () -> cmd("execute at @s run summon cow ~4 ~ ~ {NoAI:1b}"));
        then(20, () -> { check("hitboxy wylaczone", !mc.debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES)); mc.gameMode.attack(mc.player, mc.level.entitiesForRendering().iterator().next()); cmd("gamemode survival", "kill @s"); });
        then(10, () -> { check("waypoint po smierci", Ways.LIST.stream().anyMatch(w -> w.name.equals("Ostatnia śmierć"))); mc.player.respawn(); });
        then(5, () -> mc.getWindow().setWindowed(854, 480));
        then(6, () -> mc.gui.setScreen(new ZorzaScreen()));
        then(1, () -> { if (menu().where("place:done") != null) click("place:done"); click("tab:HUD"); });
        then(2, () -> { shot("18-male-okno"); reach("gear:keys"); });
        then(2, () -> { shot("19-male-ustawienia"); click("tab:LOOK"); click("next:menu"); });
        then(2, () -> { shot("40-okienka-male"); click("opt:menu"); });
        then(2, () -> {
            try {
                String c = java.nio.file.Files.readString(mc.gameDirectory.toPath().resolve("config/zorza.json")), w = java.nio.file.Files.readString(mc.gameDirectory.toPath().resolve("config/zorza-waypoints.json"));
                check("zapis", c.contains("key.keyboard.v") && c.contains("#38BDF8") && w.contains("Dom na wzg") && w.contains("w_home") && w.contains("world:"));
            } catch (java.io.IOException e) {
                check("zapis " + e, false);
            }
        });
        end();
    }

    private void end() {
        then(0, () -> { System.out.println("TEST KONIEC"); mc.stop(); });
    }

    /** Sześć razy wchodzi do świata, używa menu i wychodzi; po sprzątaniu pamięci stare światy muszą zniknąć. */
    private void leaks() {
        for (int i = 0; i < 6; i++) {
            then(30, () -> world());
            then(2, () -> wake());
            then(4, () -> { for (Addon a : Addon.ALL) a.on = true; levels.add(new WeakReference<>(mc.level)); levels.add(new WeakReference<>(mc.player)); ServerData d = new ServerData("a", "test.pl", ServerData.Type.OTHER); d.setIconBytes(logo()); ServerLogo.source = () -> d; });
            for (int n = 0; n < 5; n++) {
                then(1, () -> { ZorzaScreen s = new ZorzaScreen(); screens.add(new WeakReference<>(s)); mc.gui.setScreen(s); });
                then(1, () -> click("tab:HUD"));
                then(1, () -> reach("gear:armor"));
                then(1, () -> click("tab:WAYS"));
                then(1, () -> mc.gui.screen().onClose());
            }
            then(20, () -> { ServerLogo.source = () -> null; mc.disconnectWithSavingScreen(); mc.gui.setScreen(new TitleScreen()); });
            then(4, () -> System.gc());
            then(4, () -> System.gc());
            then(1, () -> System.out.println("TEST pamiec MB " + (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_000_000 + ", zywe swiaty i gracze " + alive(levels) + "/" + levels.size() + ", zywe menu " + alive(screens) + "/" + screens.size()));
        }
        then(1, () -> check("brak wyciekow", alive(levels) <= 2 && alive(screens) <= 1));
        end();
    }

    private static long alive(List<WeakReference<Object>> l) { return l.stream().filter(r -> r.get() != null).count(); }

    private static void world() {
        mc.createWorldOpenFlows().createFreshLevel("zorza-test-" + System.currentTimeMillis(),
            new LevelSettings("Test", GameType.CREATIVE, new LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false), true, WorldDataConfiguration.DEFAULT),
            new WorldOptions(12345, false, false), r -> r.lookupOrThrow(net.minecraft.core.registries.Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), mc.gui.screen());
    }

    /** Czeka na koniec wczytywania świata. */
    private void wake() {
        if (mc.player == null || mc.gui.screen() != null && !(mc.gui.screen() instanceof ZorzaScreen)) {
            next--;
            wait = 3;
        }
    }

    private static ZorzaScreen menu() { return mc.gui.screen() instanceof ZorzaScreen s ? s : null; }
    private static void frame() { mc.gui.extractRenderState(DeltaTracker.ONE, false, true); }

    private static void click(String id) {
        frame();
        double[] w = menu().where(id);
        if (w == null) throw new IllegalStateException("brak przycisku " + id);
        mc.gui.screen().mouseClicked(at(w[0], w[1], 1), false);
        mc.gui.screen().mouseReleased(at(w[0], w[1], 1));
        if (menu() != null) frame();
    }

    private static void scrollTo(String id) {
        for (int i = 0; i < 60; i++) menu().mouseScrolled(0, 0, 0, 1);
        for (int i = 0; i < 60; i++) {
            frame();
            if (menu().where(id) != null && menu().where(id)[3] * mc.getWindow().getGuiScale() > 20) return;
            menu().mouseScrolled(0, 0, 0, -1);
        }
        throw new IllegalStateException("nie ma na stronie " + id);
    }

    private static void reach(String id) {
        scrollTo(id);
        click(id);
    }

    private static void key(int key) { mc.gui.screen().keyPressed(new KeyEvent(key, 0, 0, false)); }
    private static boolean writing() { return SDLKeyboard.SDL_TextInputActive(mc.getWindow().handle()); }
    /** Tą samą drogą, którą przychodzą litery z klawiatury; bez zgody systemu na pisanie nic nie wpisze. */
    private static void write(String s) {
        frame();
        if (writing()) mc.keyboardHandler.textInput(mc.getWindow().handle(), s);
        frame();
    }
    private static void tap(KeyMapping k) { KeyMapping.click(InputConstants.getKey(k.saveString())); }
    private static void cmd(String... all) { for (String c : all) mc.player.connection.sendCommand(c); }
    private static MouseButtonEvent at(double x, double y, int button) { return new MouseButtonEvent(x, y, new MouseButtonInfo(button, 0)); }
    private static void check(String what, boolean ok) { System.out.println("TEST " + (ok ? "OK   " : "ZLE  ") + what + (ok ? "" : " [okno aktywne: " + mc.isWindowActive() + ", ekran: " + (mc.gui.screen() == null ? "brak" : mc.gui.screen().getClass().getSimpleName()) + "]")); }
    private static void shot(String name) { Screenshot.grab(mc.gameDirectory, name + ".png", mc.gameRenderer.mainRenderTarget(), 1, c -> {}); }

    private static byte[] logo() {
        try {
            var image = new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int i = 0; i < 64 * 64; i++) image.setRGB(i % 64, i / 64, (i % 64 / 16 + i / 64 / 16) % 2 == 0 ? 0xFFFACC15 : 0xFF7C3AED);
            var out = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
