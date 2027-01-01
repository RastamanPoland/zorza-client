package pl.zorza.mod;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** Ustawienia w config/zorza.json. Uszkodzony plik oznacza ustawienia domyślne, nigdy błąd gry. */
final class Config {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("zorza.json");

    static void load() {
        try {
            if (!Files.exists(FILE)) return;
            JsonObject all = JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
            if (all.get("look") instanceof JsonObject o) {
                Look.clear = (int) number(o, "clear", 0, 90, Look.clear);
                Look.accent = (int) number(o, "accent", 0, Look.COLORS.length - 1, Look.accent);
                Look.smooth = yes(o, "smooth", Look.smooth);
                Look.title = yes(o, "title", Look.title);
            }
            for (Addon a : Addon.ALL) {
                if (!(all.get(a.id) instanceof JsonObject o)) continue;
                a.on = yes(o, "on", a.on);
                a.x = number(o, "x", 0, 1, a.x);
                a.y = number(o, "y", 0, 1, a.y);
                a.clear = (int) number(o, "clear", 0, 100, a.clear);
                a.size = (int) number(o, "size", 50, a.visible ? 200 : 300, a.size);
                a.back = (int) number(o, "back", 0, Look.COLORS.length - 1, a.back);
                a.extra = (int) number(o, "extra", a.extraMin, a.extraMax, a.extra);
                a.color = (int) number(o, "color", 0, Look.COLORS.length - 1, a.color);
            }
        } catch (Exception e) {
            System.err.println("[Zorza] config: " + e);
        }
    }

    static void save() {
        try {
            JsonObject all = new JsonObject(), look = new JsonObject();
            look.addProperty("clear", Look.clear);
            look.addProperty("accent", Look.accent);
            look.addProperty("smooth", Look.smooth);
            look.addProperty("title", Look.title);
            all.add("look", look);
            for (Addon a : Addon.ALL) {
                JsonObject o = new JsonObject();
                o.addProperty("on", a.on);
                if (a.visible) {
                    o.addProperty("x", a.x);
                    o.addProperty("y", a.y);
                    o.addProperty("back", a.back);
                }
                if (a.gear()) {
                    o.addProperty("clear", a.clear);
                    o.addProperty("size", a.size);
                    o.addProperty("color", a.color);
                    if (a.extraMax > 0) o.addProperty("extra", a.extra);
                }
                all.add(a.id, o);
            }
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, new GsonBuilder().setPrettyPrinting().create().toJson(all));
        } catch (Exception e) {
            System.err.println("[Zorza] config: " + e);
        }
    }

    private static double number(JsonObject o, String key, double min, double max, double fallback) {
        JsonElement v = o.get(key);
        if (v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber() || !Double.isFinite(v.getAsDouble())) return fallback;
        return Math.clamp(v.getAsDouble(), min, max);
    }

    private static boolean yes(JsonObject o, String key, boolean fallback) {
        JsonElement v = o.get(key);
        return v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isBoolean() ? v.getAsBoolean() : fallback;
    }
}
