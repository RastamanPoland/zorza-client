package pl.zorza.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.KeyMapping;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static pl.zorza.mod.Zorza.t;

/** Drugi wygląd menu, jak w dawnych klientach: przesuwane okienka z listami i czcionką Minecrafta. */
final class Classic {
    private static final float WIDE = 134, TITLE = 15, ROW = 13;

    private static final class Win {
        final String id;
        final float startX;
        float x, y = 8, scroll, high;
        boolean closed;
        Win(String id, float x) {
            this.id = id;
            this.x = startX = x;
        }
        String title() {
            return switch (id) {
                case "hud" -> t("On screen", "Na ekranie");
                case "game" -> t("In game", "W grze");
                case "ways" -> t("Waypoints", "Waypointy");
                default -> t("Look", "Wygląd");
            };
        }
    }
    /** Od spodu do wierzchu. */
    private static final List<Win> WINDOWS = new ArrayList<>(List.of(new Win("hud", 8), new Win("game", 150), new Win("ways", 292), new Win("look", 434)));
    /** Dodatki z rozwiniętymi ustawieniami. */
    private static final Set<Addon> EXPANDED = new HashSet<>();
    private static Win held;
    private static double grabX, grabY;

    private final ZorzaScreen s;
    private final Pen p;
    private float x, y;
    private boolean hot;
    private String hint = "", hintAbout = "";

    private Classic(ZorzaScreen s, Pen p) {
        this.s = s;
        this.p = p;
    }

    static boolean on() { return Look.MENU.v == 1; }

    /** Rozwija ustawienia dodatku i odsłania okienko, w którym jest. */
    static void show(Addon a) {
        EXPANDED.add(a);
        for (Win w : WINDOWS) if (w.id.equals(a.visible ? "hud" : "game")) w.closed = false;
    }

    static void reset() {
        for (Win w : WINDOWS) {
            w.x = w.startX;
            w.y = 8;
            w.scroll = 0;
            w.closed = false;
        }
    }

    static JsonObject save() {
        JsonObject all = new JsonObject();
        for (Win w : WINDOWS) {
            JsonObject o = new JsonObject();
            o.addProperty("x", w.x);
            o.addProperty("y", w.y);
            o.addProperty("closed", w.closed);
            all.add(w.id, o);
        }
        return all;
    }

    static void load(JsonObject all) {
        for (Win w : WINDOWS) {
            if (!(all.get(w.id) instanceof JsonObject o)) continue;
            w.x = number(o, "x", w.x);
            w.y = number(o, "y", w.y);
            w.closed = o.get("closed") instanceof JsonPrimitive v && v.isBoolean() && v.getAsBoolean();
        }
    }
    private static float number(JsonObject o, String name, float fallback) {
        return o.get(name) instanceof JsonPrimitive v && v.isNumber() && Float.isFinite(v.getAsFloat()) ? Math.clamp(v.getAsFloat(), 0, 10_000) : fallback;
    }

    private static Win under(ZorzaScreen s) {
        for (Win w : WINDOWS.reversed()) {
            float left = left(s, w), top = top(s, w);
            if (s.mx >= s.sx(left) && s.mx < s.sx(left + WIDE) && s.my >= s.sy(top) && s.my < s.sy(top + w.high)) return w;
        }
        return null;
    }
    // okienko przesunięte na dużym ekranie ma być widoczne także na małym
    private static float left(ZorzaScreen s, Win w) { return Math.clamp(w.x, 0, Math.max(0, s.w - WIDE)); }
    private static float top(ZorzaScreen s, Win w) { return Math.clamp(w.y, 0, Math.max(0, s.h - 60)); }

    static void scroll(ZorzaScreen s, double v) {
        Win w = under(s);
        if (w != null) w.scroll -= (float) v * 2 * ROW; // granice pilnuje rysowanie
    }

    static void draw(ZorzaScreen s, Pen p) {
        if (!s.busy()) held = null;
        Classic c = new Classic(s, p);
        Win top = s.busy() ? null : under(s);
        for (Win w : WINDOWS) c.window(w, w == top);
        c.tip();
    }

    // ------------------------------------------------------------ okienko

    private void window(Win w, boolean hot) {
        this.hot = hot;
        x = left(s, w);
        float top = top(s, w), from = top + TITLE, room = s.h - from - 4;
        double full = 1 - Look.CLEAR.v / 100.0;
        p.g.nextStratum();
        // wysokość treści znamy z poprzedniej klatki; pierwsza klatka zajmuje całe miejsce tylko na obliczenia
        float body = w.closed ? 0 : Math.min(room, Math.max(0, w.high - TITLE));
        rect(x - 1, top - 1, WIDE + 2, TITLE + body + 2, Pen.alpha(0xFF000000, full));
        rect(x, top, WIDE, TITLE, Pen.alpha(0xFF2B2B2B, full));
        rect(x, from - 1, WIDE, 1, Look.accent());
        if (body > 0) rect(x, from, WIDE, body, Pen.alpha(0xFF141414, full * 0.85));
        s.spot("window:body:" + w.id, x, top, WIDE, TITLE + body, () -> {});
        p.text(w.title(), s.sx(x + 5), s.sy(top + 7), 8, true, Look.TEXT);
        s.spot("window:" + w.id, x, top, WIDE, TITLE, null, () -> w.closed = !w.closed, (fx, fy) -> {
            if (held != w) {
                held = w;
                grabX = s.mx - s.sx(left(s, w));
                grabY = s.my - s.sy(top(s, w));
                WINDOWS.remove(w);
                WINDOWS.add(w);
            }
            w.x = (float) Math.clamp((s.mx - grabX) / s.k, 0, Math.max(0, s.w - WIDE));
            w.y = (float) Math.clamp((s.my - grabY) / s.k, 0, Math.max(0, s.h - 60));
        });
        boolean over = over(x + WIDE - 16, top, 16, TITLE);
        p.center(w.closed ? "+" : "-", s.sx(x + WIDE - 8), s.sy(top + 7), 8, true, over ? Look.accent() : Look.TEXT);
        s.spot("window:close:" + w.id, x + WIDE - 16, top, 16, TITLE, () -> w.closed = !w.closed);
        if (w.closed) {
            w.high = TITLE;
            return;
        }

        float bottom = from + (w.high <= TITLE ? room : body);
        s.clip(p, x, from, WIDE, bottom - from);
        y = from + 1 - w.scroll;
        switch (w.id) {
            case "hud" -> addons(true);
            case "game" -> addons(false);
            case "ways" -> ways();
            default -> look();
        }
        s.unclip(p);
        float all = y + w.scroll - from + 1, view = Math.min(room, all), max = Math.max(0, all - view);
        w.high = TITLE + view;
        w.scroll = Math.clamp(w.scroll, 0, max);
        if (max > 0) {
            float bar = Math.max(12, view * view / all);
            rect(x + WIDE - 2, from + (view - bar) * w.scroll / max, 2, bar, Look.accent());
        }
    }

    private void rect(float x, float y, float w, float h, int color) { p.rect(s.sx(x), s.sy(y), w * s.k, h * s.k, color); }
    private boolean over(float x, float y, float w, float h) { return hot && s.over(x, y, w, h); }

    private void tip() {
        if (hint.isEmpty()) return;
        List<String> lines = new ArrayList<>(p.wrap(hint, 8, 170 * s.k, 2));
        int names = lines.size();
        if (!hintAbout.isEmpty()) lines.addAll(p.wrap(hintAbout, 8, 170 * s.k, 4));
        float wide = 0;
        for (String l : lines) wide = Math.max(wide, p.width(l, 8, false) / s.k);
        float high = lines.size() * 11 + 6, left = (float) (s.mx - s.ox) / s.k + 10, top = (float) (s.my - s.oy) / s.k + 10;
        left = Math.max(2, Math.min(left, s.w - wide - 12));
        if (top + high > s.h - 2) top = Math.max(2, top - high - 16);
        p.g.nextStratum();
        rect(left - 1, top - 1, wide + 12, high + 2, Look.accent());
        rect(left, top, wide + 10, high, 0xF0101010);
        for (int i = 0; i < lines.size(); i++) p.text(lines.get(i), s.sx(left + 5), s.sy(top + 8 + i * 11), 8, false, i < names ? Look.TEXT : Look.MUTED);
    }

    // ------------------------------------------------------------ wiersze

    /** Wiersz listy; zwraca, czy jest pod myszką. „deep” to wcięte ustawienie dodatku. */
    private boolean row(String id, String text, String right, String about, boolean lit, boolean deep, Runnable click, Runnable other) {
        float left = x + (deep ? 6 : 2), wide = WIDE - (deep ? 11 : 7);
        boolean over = over(left, y, wide, ROW - 1);
        rect(left, y, wide, ROW - 1, lit ? Pen.alpha(Look.accent(), over ? 0.5 : 0.34) : over ? 0x50FFFFFF : deep ? 0x12FFFFFF : 0x24FFFFFF);
        label(text, right, about, left, wide, lit, over);
        s.spot(id, left, y, wide, ROW - 1, click, other, null);
        y += ROW;
        return over;
    }

    private void label(String text, String right, String about, float left, float wide, boolean lit, boolean over) {
        float end = right.isEmpty() ? 0 : p.width(right, 8, false) / s.k + 6;
        String shown = p.cut(text, 8, false, (wide - 8 - end) * s.k);
        p.text(shown, s.sx(left + 4), s.sy(y + 6), 8, false, lit ? Pen.mix(Look.accent(), 0xFFFFFFFF, 0.45) : 0xFFDDDDDD);
        if (!right.isEmpty()) p.text(right, s.sx(left + wide - 4) - p.width(right, 8, false), s.sy(y + 6), 8, false, Look.MUTED);
        if (!over || about.isEmpty() && shown.equals(text)) return;
        hint = text;
        hintAbout = about;
    }

    private void addons(boolean hud) {
        for (Addon a : Addon.ALL) {
            if (a.visible != hud) continue;
            boolean expanded = EXPANDED.contains(a);
            Runnable more = () -> {
                if (!EXPANDED.remove(a)) EXPANDED.add(a);
            };
            float top = y;
            row("card:" + a.id, a.name(), expanded ? "v" : ">", a.about(), a.on, false, () -> a.on = !a.on, more);
            s.spot("gear:" + a.id, x + WIDE - 21, top, 16, ROW - 1, more);
            if (!expanded) continue;
            String warning = ZorzaScreen.warning(a);
            if (warning != null) for (String l : p.wrap(warning, 8, (WIDE - 18) * s.k, 7)) {
                p.text(l, s.sx(x + 8), s.sy(y + 5), 8, false, 0xFFFDE68A);
                y += 10;
            }
            bind(a, a.mapping());
            for (Opt o : a.opts) if (a.uses(o)) option(o, true);
            row("reset:" + a.id, t("Restore defaults", "Przywróć domyślne"), "", "", false, true, () -> {
                a.resetLook();
                a.resetPlace();
            }, null);
            y += 3;
        }
    }

    private void bind(Addon a, KeyMapping mapping) {
        var key = Binds.get(a, mapping);
        String taken = Binds.taken(a, mapping, key);
        boolean wait = s.waits(a, mapping);
        String about = wait ? t("Press a key or a side mouse button. Esc removes the shortcut.", "Naciśnij klawisz albo boczny przycisk myszy. Esc usuwa skrót.")
            : taken != null ? t("Also used by: ", "Ten sam klawisz ma też: ") + taken : "";
        row("bind:" + (a == null ? "menu" : a.id), a == null ? t("Menu key", "Klawisz menu") : t("Shortcut", "Skrót"), wait ? "..." : p.cut(Binds.label(key), 8, false, 70 * s.k), about, wait, a != null, () -> s.listen(a, mapping), null);
    }

    private void option(Opt o, boolean deep) {
        String id = "opt:" + o.id;
        switch (o.kind) {
            case TOGGLE -> row(id, o.name(), o.on() ? t("on", "tak") : t("off", "nie"), o.about(), o.on(), deep, () -> o.set(o.on() ? 0 : 1), null);
            case CHOICE -> row(id, o.name(), p.cut(o.show(), 8, false, 62 * s.k), o.about(), false, deep, () -> o.set(o.v == o.max ? 0 : o.v + 1), () -> o.set(o.v == 0 ? o.max : o.v - 1));
            case COLOR -> {
                float top = y;
                row(id, o.name(), "   ", o.about(), false, deep, () -> s.pick(o.v, o.name(), o::set), null);
                rect(x + WIDE - 19, top + 1, 10, 10, 0xFF000000);
                rect(x + WIDE - 18, top + 2, 8, 8, o.v);
            }
            case SLIDER -> {
                float left = x + (deep ? 6 : 2), wide = WIDE - (deep ? 11 : 7);
                boolean over = over(left, y, wide, ROW - 1);
                rect(left, y, wide, ROW - 1, over ? 0x38FFFFFF : 0x12FFFFFF);
                rect(left, y, wide * (o.v - o.min) / (o.max - o.min), ROW - 1, Pen.alpha(Look.accent(), 0.4));
                label(o.name(), o.show(), o.about(), left, wide, false, over);
                s.spot(id, left, y, wide, ROW - 1, null, null, (fx, fy) -> o.set(o.min + Math.round((float) (Math.clamp(fx, 0, 1) * (o.max - o.min)) / o.step) * o.step));
                y += ROW;
            }
        }
    }

    private void ways() {
        if (!s.world()) {
            row("ways:none", t("Enter a world", "Wejdź do świata"), "", "", false, false, () -> {}, null);
            return;
        }
        row("ways:add", t("+ Add here", "+ Dodaj tutaj"), Ways.LIST.size() + "/" + Ways.MAX, t("Adds the place where you stand", "Dodaje miejsce, w którym stoisz"), false, false, s::addWay, null);
        String here = Ways.here();
        for (Ways.Way a : List.copyOf(Ways.LIST)) {
            float top = y;
            row("way:" + a.name, a.name, a.dimension.equals(here) ? Math.round(Ways.distance(a)) + " m >" : ">", a.x + "  " + a.y + "  " + a.z + "   " + Ways.dimension(a.dimension), a.on, false, () -> {
                a.on = !a.on;
                Ways.save();
            }, () -> s.edit(a));
            rect(x + 2, top, 2, ROW - 1, a.color);
            s.spot("way:edit:" + a.name, x + WIDE - 21, top, 16, ROW - 1, () -> s.edit(a));
        }
    }

    private void look() {
        row("place", t("Arrange on screen", "Ułóż na ekranie"), ">", t("Move and resize add-ons", "Przesuwanie i zmiana wielkości dodatków"), true, false, s::arrange, null);
        bind(null, Zorza.menuKey);
        for (Opt o : Look.ALL) option(o, false);
        y += 4;
        p.text(t("All add-ons at once", "Wszystkie dodatki naraz"), s.sx(x + 5), s.sy(y + 5), 8, false, Look.MUTED);
        y += 12;
        for (Opt o : ZorzaScreen.shared()) option(o, false);
        row("reset", t("Restore defaults", "Przywróć domyślne"), "", "", false, false, ZorzaScreen::resetAll, null);
    }
}
