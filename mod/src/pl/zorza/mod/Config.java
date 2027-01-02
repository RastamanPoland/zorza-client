package pl.zorza.mod;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Ustawienia w config/zorza.json. Uszkodzony plik oznacza ustawienia domyślne, nigdy błąd gry. */
final class Config {
    private static final Path DIR = FabricLoader.getInstance().getConfigDir();
    private static final long MAX = 2_000_000;

    static void load() {
        JsonObject all = read("zorza.json");
        if (all.get("look") instanceof JsonObject o) for (Opt p : Look.ALL) p.load(o.get(p.id));
        if (all.get("windows") instanceof JsonObject o) Classic.load(o);
        for (Addon a : Addon.ALL) {
            if (!(all.get(a.id) instanceof JsonObject o)) continue;
            if (o.get("on") instanceof JsonPrimitive v && v.isBoolean()) a.on = v.getAsBoolean();
            a.x = part(o.get("x"), a.x);
            a.y = part(o.get("y"), a.y);
            if (o.get("key") instanceof JsonPrimitive v && v.isString()) {
                try {
                    a.key = InputConstants.getKey(v.getAsString());
                } catch (RuntimeException e) {
                    a.key = InputConstants.UNKNOWN;
                }
            }
            for (Opt p : a.opts) p.load(o.get(p.id));
        }
    }

    static void save() {
        JsonObject all = new JsonObject(), look = new JsonObject();
        for (Opt p : Look.ALL) look.add(p.id, p.save());
        all.add("look", look);
        all.add("windows", Classic.save());
        for (Addon a : Addon.ALL) {
            JsonObject o = new JsonObject();
            o.addProperty("on", a.on);
            if (a.visible) {
                o.addProperty("x", a.x);
                o.addProperty("y", a.y);
            }
            if (a.key != InputConstants.UNKNOWN) o.addProperty("key", a.key.getName());
            for (Opt p : a.opts) o.add(p.id, p.save());
            all.add(a.id, o);
        }
        write("zorza.json", all);
    }

    static JsonObject read(String name) {
        Path file = DIR.resolve(name);
        try {
            if (Files.exists(file) && Files.size(file) <= MAX) return JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            System.err.println("[Zorza] " + name + ": " + e);
        }
        return new JsonObject();
    }

    /** Najpierw plik obok, potem podmiana: wyłączenie komputera w trakcie nie zniszczy ustawień. */
    static void write(String name, JsonObject o) {
        try {
            Files.createDirectories(DIR);
            Path tmp = DIR.resolve(name + ".tmp");
            Files.writeString(tmp, new GsonBuilder().setPrettyPrinting().create().toJson(o));
            Files.move(tmp, DIR.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            System.err.println("[Zorza] " + name + ": " + e);
        }
    }

    private static double part(JsonElement v, double fallback) {
        return v instanceof JsonPrimitive p && p.isNumber() && Double.isFinite(p.getAsDouble()) ? Math.clamp(p.getAsDouble(), 0, 1) : fallback;
    }
}
