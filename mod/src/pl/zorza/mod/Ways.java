package pl.zorza.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static pl.zorza.mod.Zorza.t;

/** Waypointy bieżącego świata lub serwera, zapisane w config/zorza-waypoints.json. W pamięci są tylko te z tego świata. */
public final class Ways {
    static final int MAX = 200, NAME = 32;
    public static final List<String> ICONS = List.of("", "w_home", "w_bed", "w_chest", "w_pick", "w_gem", "w_cave", "w_sword", "death", "w_portal", "w_tree", "food", "fire", "w_star", "w_heart", "w_flag");

    public static final class Way {
        public String name;
        public String dimension;
        /** Jedna z ICONS; pusta = pierwsza litera nazwy. */
        public String icon = "";
        public int x, y, z, color;
        public boolean on = true;
        boolean death;
    }

    public static final List<Way> LIST = new ArrayList<>();
    private static String world;
    private static boolean dead;

    private static String key() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        if (mc.getCurrentServer() != null) return "server:" + mc.getCurrentServer().ip.toLowerCase(Locale.ROOT);
        var local = mc.getSingleplayerServer();
        return local == null ? null : "world:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
    }

    static String here() {
        var level = Minecraft.getInstance().level;
        return level == null ? "" : level.dimension().identifier().toString();
    }

    static String dimension(String id) {
        return switch (id) {
            case "minecraft:overworld" -> t("Overworld", "Świat");
            case "minecraft:the_nether" -> t("Nether", "Nether");
            case "minecraft:the_end" -> t("The End", "Kres");
            default -> id.substring(id.indexOf(':') + 1);
        };
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        String now = key();
        if (!java.util.Objects.equals(now, world)) {
            world = now;
            dead = false;
            load();
        }
        if (mc.player == null) return;
        boolean gone = mc.player.isDeadOrDying();
        if (gone && !dead && Addon.WAYPOINTS.opt("death").on()) {
            LIST.removeIf(w -> w.death); // liczy się tylko ostatnia śmierć
            Way w = add(t("Last death", "Ostatnia śmierć"));
            if (w != null) {
                w.death = true;
                w.icon = "death";
                w.color = 0xFFFB7185;
                save();
            }
        }
        dead = gone;
    }

    /** Dodaje miejsce, w którym stoi gracz; null, gdy lista jest pełna. */
    public static Way add(String name) {
        var p = Minecraft.getInstance().player;
        if (p == null || world == null || LIST.size() >= MAX) return null;
        Way w = new Way();
        w.name = name;
        w.dimension = here();
        w.x = p.getBlockX();
        w.y = p.getBlockY();
        w.z = p.getBlockZ();
        w.color = Look.COLORS[1 + LIST.size() % 7];
        LIST.add(w);
        save();
        return w;
    }

    static double distance(Way w) {
        var p = Minecraft.getInstance().player;
        return p == null ? 0 : p.position().distanceTo(new Vec3(w.x + 0.5, w.y, w.z + 0.5));
    }

    private static void load() {
        LIST.clear();
        if (world == null || !(Config.read("zorza-waypoints.json").get(world) instanceof JsonArray all)) return;
        for (JsonElement e : all) {
            if (LIST.size() >= MAX) return;
            try {
                JsonObject o = e.getAsJsonObject();
                Way w = new Way();
                w.name = clean(o.get("name").getAsString());
                w.dimension = o.get("dimension").getAsString();
                w.x = coordinate(o.get("x").getAsInt());
                w.y = coordinate(o.get("y").getAsInt());
                w.z = coordinate(o.get("z").getAsInt());
                Integer c = Opt.parse(o.get("color").getAsString());
                w.color = c == null ? Look.COLORS[1] : c;
                w.on = o.get("on").getAsBoolean();
                String icon = o.has("icon") ? o.get("icon").getAsString() : "";
                w.icon = ICONS.contains(icon) ? icon : "";
                w.death = o.has("death") && o.get("death").getAsBoolean();
                LIST.add(w);
            } catch (RuntimeException ignored) {
                // pojedynczy zły wpis pomijamy
            }
        }
    }

    static void save() {
        if (world == null) return;
        JsonArray all = new JsonArray();
        for (Way w : LIST) {
            JsonObject o = new JsonObject();
            o.addProperty("name", w.name);
            o.addProperty("dimension", w.dimension);
            o.addProperty("x", w.x);
            o.addProperty("y", w.y);
            o.addProperty("z", w.z);
            o.addProperty("color", Opt.hex(w.color));
            o.addProperty("on", w.on);
            if (!w.icon.isEmpty()) o.addProperty("icon", w.icon);
            if (w.death) o.addProperty("death", true);
            all.add(o);
        }
        JsonObject file = Config.read("zorza-waypoints.json");
        if (all.isEmpty()) file.remove(world);
        else file.add(world, all);
        Config.write("zorza-waypoints.json", file);
    }

    static int coordinate(int v) { return Math.clamp(v, -30_000_000, 30_000_000); }

    static String clean(String s) {
        s = s.replaceAll("[\\p{Cntrl}§]", "").strip();
        return s.length() > NAME ? s.substring(0, NAME) : s;
    }

    /** Miejsce na ekranie dla punktu w świecie; null, gdy jest za plecami albo poza ekranem. */
    static float[] project(Pen p, Vec3 at) {
        var renderer = Minecraft.getInstance().gameRenderer;
        var camera = renderer.mainCamera();
        var forward = camera.forwardVector();
        Vec3 to = at.subtract(camera.position());
        if (to.x * forward.x() + to.y * forward.y() + to.z * forward.z() <= 0.1) return null;
        Vec3 s = renderer.projectPointToScreen(at);
        float x = (float) ((s.x + 1) / 2 * p.width), y = (float) ((1 - s.y) / 2 * p.height);
        return x < -50 || y < -50 || x > p.width + 50 || y > p.height + 50 ? null : new float[]{x, y};
    }

    /** Ikonka albo pierwsza litera nazwy, wyśrodkowana w (x, y). */
    static void symbol(Pen p, Way w, String icon, float x, float y, float size, int color) {
        if (!icon.isEmpty()) p.icon(icon, x - size * 0.65f, y - size * 0.65f, size * 1.3f, color);
        else if (!w.name.isEmpty()) p.center(w.name.substring(0, w.name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT), x, y, size / p.u, true, color);
    }

    /** Znaczniki na ekranie gry. Rysowane przed dodatkami, więc nigdy ich nie zasłaniają. */
    public static void drawAll(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        Addon a = Addon.WAYPOINTS;
        if (!a.on || LIST.isEmpty() || mc.player == null) return;
        String here = here();
        int far = a.opt("far").v, label = a.opt("label").v;
        List<Way> order = new ArrayList<>(LIST);
        order.removeIf(w -> !w.on || !w.dimension.equals(here) || far > 0 && distance(w) > far);
        order.sort((c, d) -> Double.compare(distance(d), distance(c)));
        try (Pen p = new Pen(g)) {
            p.u = p.gui * a.opt("size").v / 100f;
            for (Way w : order) {
                Vec3 at = new Vec3(w.x + 0.5, w.y + 1.3, w.z + 0.5);
                float[] s = project(p, at);
                if (s == null) continue;
                float x = s[0], y = s[1];
                boolean aimed = Math.hypot(x - p.width / 2f, y - p.height / 2f) < 30 * p.gui;
                float r = 8 * p.u;
                p.round(x - r - p.u, y - r - p.u, 2 * (r + p.u), 2 * (r + p.u), r + p.u, 0x990A0D18);
                p.round(x - r, y - r, 2 * r, 2 * r, r, w.color);
                symbol(p, w, w.icon, x, y, 9 * p.u, Pen.on(w.color));
                String text = (label == 1 || label == 0 && aimed ? w.name : "") + (a.opt("distance").on() ? (label == 1 || label == 0 && aimed ? "  " : "") + Math.round(distance(w)) + " m" : "");
                if (text.isBlank()) continue;
                float tw = p.width(text, 8, true) + 8 * p.u;
                p.round(x - tw / 2, y + r + 3 * p.u, tw, 12 * p.u, 4 * p.u, 0x990A0D18);
                p.center(text, x, y + r + 9 * p.u, 8, true, Look.TEXT);
            }
        }
    }
}
