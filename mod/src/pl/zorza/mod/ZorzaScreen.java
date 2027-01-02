package pl.zorza.mod;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.network.chat.Component;

import java.awt.Color;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

import static pl.zorza.mod.Zorza.t;

/** Menu pod prawym Shiftem: dodatki, ich ustawienia, waypointy, wygląd i układanie na ekranie. */
public final class ZorzaScreen extends Screen {
    private enum Page { HUD, GAME, WAYS, LOOK, ADDON, WAY, PLACING }
    interface Drag { void to(double x, double y); }
    /** Miejsce, które reaguje na myszkę. „drag” dostaje położenie myszki w tym miejscu (0–1). */
    private record Spot(String id, float x, float y, float w, float h, Runnable click, Runnable right, Drag drag) {
        boolean has(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }
    /** Pole, w którym gracz właśnie pisze. */
    private static final class Field {
        final String id;
        final int max;
        final IntPredicate allowed;
        final Consumer<String> change;
        String text;
        boolean all;
        Field(String id, String text, int max, IntPredicate allowed, Consumer<String> change) {
            this.id = id;
            this.text = text;
            this.max = max;
            this.allowed = allowed;
            this.change = change;
        }
    }
    /** Chwycony róg dodatku: strona, punkt, który ma stać w miejscu, oraz wymiary z chwili chwycenia. */
    private record Grip(Addon a, int sx, int sy, float x, float y, float w, float h, int size, double offX, double offY) {}
    private record Place(Addon addon, double x, double y, int size) {}

    private static final float SIDE = 132, EDGE = 4;
    private Page page = Page.HUD, from = Page.HUD;
    private Addon open;
    private Ways.Way way;
    private String search = "";
    private Field field;
    private boolean typing;
    private final List<Spot> spots = new ArrayList<>();
    private Spot dragging;
    double mx, my;
    float k, ox, oy, w, h;
    private float clipTop, clipBottom;
    private float scroll, scrollMax;
    /** Czekanie na klawisz: dla dodatku albo dla klawisza z ustawień gry. */
    private boolean listening;
    private Addon listenAddon;
    private KeyMapping listenKey;
    /** Okienko koloru. */
    private IntConsumer picking;
    private String pickName = "";
    private float hue, sat, val;
    private Ways.Way deleting;
    /** Układanie. */
    private Addon moved, chosen;
    private Grip resizing;
    private float[] bar = new float[4], card = new float[4];
    private double grabX, grabY;
    private float guideX = -1, guideY = -1;
    private final ArrayDeque<List<Place>> undo = new ArrayDeque<>();
    /** Gdzie była lista, z której otwarto ustawienia dodatku albo waypoint. */
    private float listScroll;
    /** Otwarte klawiszem waypointów, a nie klawiszem menu. */
    private boolean quick;

    /** Miejsce, w którym gracz zamknął menu; następne otwarcie zaczyna dokładnie tam. */
    private record Last(Page page, Page from, Addon open, Ways.Way way, String search, float scroll, float listScroll, Addon chosen, List<List<Place>> undo) {}
    private static Last last;

    public ZorzaScreen() {
        super(Component.literal("Zorza"));
        if (last == null) return;
        page = last.page;
        from = last.from;
        open = last.open;
        way = last.way;
        search = last.search;
        scroll = last.scroll;
        listScroll = last.listScroll;
        chosen = last.chosen != null && last.chosen.on ? last.chosen : null;
        undo.addAll(last.undo);
        if (page == Page.WAY && !Ways.LIST.contains(way)) { // usunięty albo z innego świata
            page = Page.WAYS;
            way = null;
            scroll = 0;
        }
    }

    public static ZorzaScreen waypoints() {
        ZorzaScreen s = new ZorzaScreen();
        s.search = "";
        s.go(Page.WAYS);
        s.quick = true;
        return s;
    }

    private double scale() { return Math.max(1, minecraft.getWindow().getGuiScale()); }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        if (minecraft.level == null) Title.background(g); // otwarte z menu głównego
        if (page != Page.PLACING && !windows()) extractBlurredBackground(g);
        g.fill(0, 0, width, height, page == Page.PLACING || windows() ? 0x40000000 : 0x66030409);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        aim(minecraft.mouseHandler.getScaledXPos(minecraft.getWindow()), minecraft.mouseHandler.getScaledYPos(minecraft.getWindow()));
        spots.clear();
        Addon.sample = true;
        if (page == Page.PLACING) Addon.drawAll(g);
        try (Pen p = new Pen(g)) {
            clipTop = 0;
            clipBottom = p.height;
            // menu ma stałą wielkość liter, a w małym oknie mieści po prostu mniej kart
            k = Math.max(1.35f, p.height * 0.8f / 440);
            w = Math.min(720, p.width * 0.96f / k);
            h = Math.min(440, p.height * 0.95f / k);
            ox = Math.round((p.width - w * k) / 2);
            oy = Math.round((p.height - h * k) / 2);
            p.u = k;
            if (Classic.on() && page == Page.ADDON) { // tu ustawienia rozwijają się w okienku
                Classic.show(open);
                go(Page.HUD);
            }
            if (windows()) {
                ox = oy = 0;
                // litery Minecrafta są równe tylko w pełnych wielokrotnościach: 8 / 10 * k ma być liczbą całkowitą
                p.u = k = Math.max(1, Math.round(p.height / 450f)) * 1.25f;
                p.smooth = false;
                w = p.width / k;
                h = p.height / k;
                Classic.draw(this, p);
                p.smooth = true;
            } else if (page == Page.PLACING) placing(p);
            else menu(p);
            if (picking != null) picker(p);
        } finally {
            Addon.sample = false;
        }
        typing(field != null);
    }

    /** System wysyła litery (też polskie i z innych alfabetów) tylko wtedy, gdy ktoś poprosi o pisanie. */
    private void typing(boolean on) {
        if (typing == on) return;
        typing = on;
        minecraft.onTextInputFocusChange(this, on);
    }

    // ------------------------------------------------------------ klocki (współrzędne w jednostkach menu)

    float sx(float x) { return ox + x * k; }
    float sy(float y) { return oy + y * k; }

    boolean over(float x, float y, float w, float h) {
        return dragging == null && mx >= sx(x) && mx < sx(x + w) && my >= Math.max(clipTop, sy(y)) && my < Math.min(clipBottom, sy(y + h));
    }

    void spot(String id, float x, float y, float w, float h, Runnable click, Runnable right, Drag drag) {
        float top = Math.max(clipTop, sy(y)), bottom = Math.min(clipBottom, sy(y + h));
        if (bottom > top) spots.add(new Spot(id, sx(x), top, w * k, bottom - top, click, right, drag));
    }
    void spot(String id, float x, float y, float w, float h, Runnable click) { spot(id, x, y, w, h, click, null, null); }

    private void box(Pen p, float x, float y, float w, float h, float r, int color) { p.round(sx(x), sy(y), w * k, h * k, Classic.on() ? 0 : r * k, color); }

    private void button(Pen p, String id, float x, float y, float w, float h, String icon, String label, int color, Runnable click) {
        boolean over = over(x, y, w, h);
        box(p, x, y, w, h, 7, color != 0 ? over ? Pen.mix(color, 0xFFFFFFFF, 0.2) : color : over ? 0x40FFFFFF : 0x1FFFFFFF);
        int ink = color != 0 ? Pen.on(color) : Look.TEXT;
        float tw = p.width(label, 10, true) / k, iw = icon == null ? 0 : label.isEmpty() ? 13 : 18, at = x + (w - tw - iw) / 2;
        if (icon != null) p.icon(icon, sx(at), sy(y + h / 2 - 6.5f), 13 * k, ink);
        p.text(label, sx(at + iw), sy(y + h / 2), 10, true, ink);
        spot(id, x, y, w, h, click);
    }

    private void toggle(Pen p, float x, float y, boolean on) {
        box(p, x, y, 26, 14, 7, on ? Look.accent() : 0x38FFFFFF);
        box(p, on ? x + 14 : x + 2, y + 2, 10, 10, 5, on ? Pen.on(Look.accent()) : 0xFFC9CFEA);
    }

    private void input(Pen p, String id, float x, float y, float w, String icon, String value, String hint, int max, IntPredicate allowed, Consumer<String> change) {
        boolean focus = field != null && field.id.equals(id);
        box(p, x - 1, y - 1, w + 2, 24, 8, focus ? Look.accent() : 0x30FFFFFF);
        box(p, x, y, w, 22, 7, 0xFF10152A);
        float at = x + 8;
        if (icon != null) {
            p.icon(icon, sx(at), sy(y + 5), 12 * k, Look.MUTED);
            at += 17;
        }
        String s = focus ? field.text : value;
        float room = (x + w - 8 - at) * k;
        while (s.length() > 1 && p.width(s, 10, false) > room) s = s.substring(1); // widać koniec, czyli miejsce pisania
        if (focus && field.all && !s.isEmpty()) p.rect(sx(at) - k, sy(y + 4), p.width(s, 10, false) + 2 * k, 14 * k, Pen.alpha(Look.accent(), 0.4));
        p.text(s.isEmpty() && !focus ? hint : s, sx(at), sy(y + 11), 10, false, s.isEmpty() && !focus ? Look.MUTED : Look.TEXT);
        if (focus) minecraft.textInputManager().setTextInputArea(Math.round(sx(x) / p.gui), Math.round(sy(y) / p.gui), Math.round(sx(x + w) / p.gui), Math.round(sy(y + 22) / p.gui));
        if (focus && System.nanoTime() / 500_000_000L % 2 == 0) p.rect(sx(at) + p.width(s, 10, false) + k, sy(y + 5), Math.max(1, k * 0.8f), 12 * k, Look.accent());
        spot(id, x, y, w, 22, () -> {
            field = new Field(id, value, max, allowed, change);
            field.all = true;
        });
    }

    // ------------------------------------------------------------ menu

    private void menu(Pen p) {
        double full = 1 - Look.CLEAR.v / 100.0;
        if (Classic.on()) p.rect(ox, oy, w * k, h * k, Pen.alpha(0xFF141414, full));
        else p.round(ox, oy, w * k, h * k, 16 * k, Pen.alpha(0xFF0B0F1D, full), Pen.alpha(0xFF14122A, full));
        p.rect(sx(SIDE), sy(12), Math.max(1, k * 0.6f), (h - 24) * k, 0x18FFFFFF);

        p.round(sx(14), sy(14), 26 * k, 26 * k, 8 * k, Look.accent(), Pen.mix(Look.accent(), 0xFF8B5CF6, 0.75));
        p.center("Z", sx(27), sy(27), 15, true, Look.DARK);
        p.text("Zorza", sx(48), sy(27), 14, true, Look.TEXT);
        side(p, 56, "screen", t("On screen", "Na ekranie"), Page.HUD);
        side(p, 88, "crosshair", t("In game", "W grze"), Page.GAME);
        side(p, 120, "waypoint", t("Waypoints", "Waypointy"), Page.WAYS);
        side(p, 152, "look", t("Look", "Wygląd"), Page.LOOK);
        button(p, "place", 10, h - 38, SIDE - 20, 26, null, t("Arrange", "Ułóż na ekranie"), Look.accent(), () -> go(Page.PLACING));

        switch (page) {
            case HUD, GAME -> addons(p);
            case ADDON -> addon(p);
            case WAYS -> ways(p);
            case WAY -> way(p);
            default -> look(p);
        }
    }

    private void side(Pen p, float y, String icon, String label, Page to) {
        boolean on = page == to || (page == Page.ADDON || page == Page.WAY) && from == to, over = over(8, y, SIDE - 16, 28);
        box(p, 8, y, SIDE - 16, 28, 8, on ? Pen.alpha(Look.accent(), 0.18) : over ? 0x18FFFFFF : 0);
        p.icon(icon, sx(16), sy(y + 7), 14 * k, on ? Look.accent() : Look.MUTED);
        p.text(label, sx(37), sy(y + 14), 10.5f, true, on ? Look.TEXT : Look.MUTED);
        spot("tab:" + to, 8, y, SIDE - 16, 28, () -> {
            search = "";
            go(to);
        });
    }

    /** Czy widać okienka w stylu dawnych klientów. Waypoint i układanie mają własne strony w obu wyglądach. */
    private boolean windows() { return Classic.on() && page != Page.PLACING && page != Page.WAYS && page != Page.WAY; }
    boolean busy() { return dragging != null; }
    boolean world() { return minecraft.player != null; }
    boolean waits(Addon a, KeyMapping mapping) { return listening && listenAddon == a && listenKey == mapping; }
    void arrange() { go(Page.PLACING); }
    void edit(Ways.Way a) {
        way = a;
        go(Page.WAY);
    }
    void addWay() {
        Ways.Way made = Ways.add(t("Place ", "Miejsce ") + (Ways.LIST.size() + 1));
        if (made != null) edit(made);
    }
    void listen(Addon a, KeyMapping mapping) {
        listening = true;
        listenAddon = a;
        listenKey = mapping;
    }
    void pick(int color, String name, IntConsumer set) {
        picking = set;
        pickName = name;
        pick(color);
        field = null;
    }
    void clip(Pen p, float x, float y, float w, float h) {
        clipTop = sy(y);
        clipBottom = sy(y + h);
        p.g.enableScissor(Math.round(sx(x)), Math.round(clipTop), Math.round(sx(x + w)), Math.round(clipBottom));
    }
    void unclip(Pen p) {
        p.g.disableScissor();
        clipTop = 0;
        clipBottom = p.height;
    }

    private void go(Page to) {
        if (to == Page.ADDON || to == Page.WAY) {
            from = page;
            listScroll = scroll;
        }
        page = to;
        scroll = 0;
        field = null;
        deleting = null;
        listening = false;
        picking = null;
        chosen = moved = null;
        resizing = null;
        guideX = guideY = -1;
        if (to == Page.PLACING) undo.clear();
    }

    /** Wraca na listę w to samo miejsce, z którego gracz wszedł w ustawienia. */
    private void back() {
        float at = listScroll;
        go(from);
        scroll = at;
    }

    private void header(Pen p, String title, String about, boolean back) {
        float x = SIDE + 16;
        if (back) {
            button(p, "back", x, 15, 26, 24, "back", "", 0, this::back);
            x += 34;
        }
        p.text(title, sx(x), sy(21), 14, true, Look.TEXT);
        p.text(p.cut(about, 9, false, (w - x - (page == Page.ADDON ? 120 : 190)) * k), sx(x), sy(36), 9, false, Look.MUTED);
    }

    /** Otwiera przewijaną część strony. Rysunek wewnątrz zaczyna się od „top − scroll”. */
    private float begin(Pen p, float top) {
        clipTop = sy(top);
        clipBottom = sy(h - 10);
        p.g.enableScissor(Math.round(sx(SIDE + 1)), Math.round(clipTop), Math.round(sx(w)), Math.round(clipBottom));
        return top - scroll;
    }

    private void end(Pen p, float top, float bottom) {
        p.g.disableScissor();
        float view = h - 10 - top, all = bottom + scroll - top;
        clipTop = 0;
        clipBottom = p.height;
        scrollMax = Math.max(0, all - view);
        scroll = Math.clamp(scroll, 0, scrollMax);
        if (scrollMax <= 0) return;
        float bar = Math.max(24, view * view / all), y = top + (view - bar) * scroll / scrollMax;
        box(p, w - 9, top, 4, view, 2, 0x14FFFFFF);
        box(p, w - 9, y, 4, bar, 2, over(w - 14, top, 14, view) ? Look.TEXT : 0x70FFFFFF);
        spot("scroll", w - 14, top, 14, view, null, null, (fx, fy) -> scroll = (float) Math.clamp((fy * view - bar / 2) / (view - bar) * scrollMax, 0, scrollMax));
    }

    private void addons(Pen p) {
        boolean hud = page == Page.HUD;
        header(p, hud ? t("On screen", "Na ekranie") : t("In game", "W grze"), hud ? t("Information shown while you play", "Informacje widoczne podczas gry") : t("Changes in the game itself", "Zmiany w samej grze"), false);
        input(p, "search", w - 176, 16, 160, "search", search, t("Search all", "Szukaj wszędzie"), 30, c -> true, s -> {
            search = s;
            scroll = 0;
        });
        String find = search.strip().toLowerCase(Locale.ROOT);
        List<Addon> list = Addon.ALL.stream().filter(a -> find.isEmpty() ? a.visible == hud : (a.name() + " " + a.about()).toLowerCase(Locale.ROOT).contains(find)).toList();
        float left = SIDE + 14, room = w - left - 18;
        int cols = Math.max(1, (int) ((room + 8) / 178));
        float cw = (room - 8 * (cols - 1)) / cols, ch = 68, y = begin(p, 52);
        for (int i = 0; i < list.size(); i++) card(p, list.get(i), left + i % cols * (cw + 8), y + i / cols * (ch + 8), cw, ch);
        float bottom = y + (list.size() + cols - 1) / cols * (ch + 8);
        if (list.isEmpty()) p.text(t("Nothing found", "Nic nie znaleziono"), sx(left + 4), sy(y + 14), 10, false, Look.MUTED);
        end(p, 52, bottom);
    }

    private void card(Pen p, Addon a, float x, float y, float cw, float ch) {
        if (sy(y + ch) < clipTop || sy(y) > clipBottom) return;
        boolean over = over(x, y, cw, ch);
        box(p, x, y, cw, ch, 10, a.on ? Pen.alpha(Look.accent(), over ? 0.24 : 0.15) : over ? 0x20FFFFFF : 0x10FFFFFF);
        p.icon(a.id, sx(x + 10), sy(y + 9), 18 * k, a.on ? Look.accent() : Look.MUTED);
        p.text(p.cut(a.name(), 10.5f, true, (cw - 74) * k), sx(x + 34), sy(y + 18), 10.5f, true, a.on ? Look.TEXT : 0xFFC9CFEA);
        toggle(p, x + cw - 35, y + 11, a.on);
        List<String> lines = p.wrap(a.about(), 8.5f, (cw - 44) * k, 2);
        for (int i = 0; i < lines.size(); i++) p.text(lines.get(i), sx(x + 10), sy(y + 39 + i * 12), 8.5f, false, Look.MUTED);
        Runnable settings = () -> {
            open = a;
            go(Page.ADDON);
        };
        spot("card:" + a.id, x, y, cw, ch, () -> a.on = !a.on, settings, null);
        boolean gear = over(x + cw - 31, y + ch - 30, 25, 25);
        if (gear) box(p, x + cw - 31, y + ch - 30, 25, 25, 7, 0x28FFFFFF);
        p.icon("gear", sx(x + cw - 26), sy(y + ch - 25), 15 * k, gear ? Look.TEXT : Look.MUTED);
        spot("gear:" + a.id, x + cw - 31, y + ch - 30, 25, 25, settings);
    }

    // ------------------------------------------------------------ ustawienia

    private void addon(Pen p) {
        Addon a = open;
        header(p, a.name(), a.about(), true);
        p.text(a.on ? t("On", "Włączone") : t("Off", "Wyłączone"), sx(w - 52) - p.width(a.on ? t("On", "Włączone") : t("Off", "Wyłączone"), 10, true), sy(27), 10, true, a.on ? Look.accent() : Look.MUTED);
        toggle(p, w - 44, 20, a.on);
        spot("on", w - 100, 14, 86, 26, () -> a.on = !a.on);
        float left = SIDE + 14, room = w - left - 18, y = begin(p, 52);
        if (a.visible || a == Addon.CROSSHAIR || a == Addon.OUTLINE || a == Addon.HITBOX) {
            box(p, left, y, room, 92, 10, 0x12FFFFFF);
            preview(p, left + room / 2, y + 46, room);
            y += 100;
        }
        if (warning(a) != null) y = warning(p, left, y, room, warning(a));
        y = bind(p, left, y, room, a, a.mapping());
        for (Opt o : a.opts) if (a.uses(o)) y = option(p, left, y, room, o);
        button(p, "reset", left, y + 6, 150, 24, null, t("Restore defaults", "Przywróć domyślne"), 0, () -> {
            a.resetLook();
            a.resetPlace();
        });
        end(p, 52, y + 36);
    }

    static String warning(Addon a) {
        if (a == Addon.FREELOOK) return Freelook.banned() ? t("This server forbids freelook, so it is turned off here.", "Ten serwer zakazuje rozglądania się, więc tutaj jest wyłączone.")
            : t("Some servers ban for freelook. On Hypixel it turns itself off.", "Część serwerów karze za tę funkcję. Na Hypixelu wyłącza się sama.");
        return a == Addon.HITBOX || a == Addon.BRIGHT ? t("Check the rules of your server before you use this.", "Zanim użyjesz tego na serwerze, sprawdź jego zasady.") : null;
    }

    private float warning(Pen p, float x, float y, float room, String text) {
        box(p, x, y, room, 24, 8, 0x28FACC15);
        p.text(p.cut(text, 9, false, (room - 20) * k), sx(x + 10), sy(y + 12), 9, false, 0xFFFDE68A);
        return y + 30;
    }

    private void preview(Pen p, float cx, float cy, float room) {
        Addon a = open;
        if (a.visible) {
            a.pen(p);
            float pw = a.width(p), ph = a.height(p);
            if (pw > 0 && ph > 0) {
                p.u *= Math.min(1, Math.min(80 * k / ph, (room - 30) * k / pw));
                a.paint(p, sx(cx) - a.width(p) / 2, sy(cy) - a.height(p) / 2);
            }
            p.u = k;
            p.smooth = true;
            if (pw <= 0) p.center(t("You will see the preview in a world", "Podgląd zobaczysz w świecie"), sx(cx), sy(cy), 10, false, Look.MUTED);
        } else if (a == Addon.CROSSHAIR) {
            box(p, cx - 90, cy - 36, 90, 72, 0, 0xFF87B5E8);
            box(p, cx, cy - 36, 90, 72, 0, 0xFF3B4A2F);
            Addon.crosshair(p, sx(cx - 45), sy(cy));
            Addon.crosshair(p, sx(cx + 45), sy(cy));
        } else {
            float s = 60, line = a == Addon.OUTLINE ? 1.6f * a.opt("size").v / 100f : 1.6f, x = cx - s / 2, y = cy - s / 2;
            int color = a == Addon.OUTLINE ? Addon.outlineColor() : a.text();
            box(p, x, y, s, s, 0, 0xFF6B8F4E);
            box(p, x, y, s, line, 0, color);
            box(p, x, y + s - line, s, line, 0, color);
            box(p, x, y + line, line, s - 2 * line, 0, color);
            box(p, x + s - line, y + line, line, s - 2 * line, 0, color);
        }
    }

    private static final float ROW = 42;

    private void row(Pen p, float x, float y, float room, String name, String about, float control) {
        box(p, x, y, room, ROW - 5, 8, over(x, y, room, ROW - 5) ? 0x18FFFFFF : 0x0EFFFFFF);
        p.text(p.cut(name, 10.5f, true, (room - control - 24) * k), sx(x + 10), sy(y + 12), 10.5f, true, Look.TEXT);
        p.text(p.cut(about, 8.5f, false, (room - control - 24) * k), sx(x + 10), sy(y + 26), 8.5f, false, Look.MUTED);
    }

    /** Wiersz ze skrótem klawiszowym. */
    private float bind(Pen p, float x, float y, float room, Addon a, KeyMapping mapping) {
        InputConstants.Key key = Binds.get(a, mapping);
        String taken = Binds.taken(a, mapping, key);
        boolean wait = waits(a, mapping);
        String about = wait ? t("Press a key or a side mouse button. Esc removes the shortcut.", "Naciśnij klawisz albo boczny przycisk myszy. Esc usuwa skrót.")
            : taken != null ? t("Also used by: ", "Ten sam klawisz ma też: ") + taken
            : mapping != null && a != null && a != Addon.WAYPOINTS ? t("The key that starts it", "Klawisz, który to uruchamia")
            : a == null ? t("Opens and closes this menu", "Otwiera i zamyka to menu") : mapping != null ? t("Opens the list of waypoints", "Otwiera listę waypointów") : t("Turns this on and off during the game", "Włącza i wyłącza w trakcie gry");
        row(p, x, y, room, a == null ? t("Menu key", "Klawisz menu") : t("Shortcut", "Skrót"), about, 130);
        if (taken != null && !wait) box(p, x, y, 3, ROW - 5, 1, 0xFFFACC15);
        button(p, "bind:" + (a == null ? "menu" : a.id), x + room - 130, y + 7, 122, 23, null, wait ? t("Press a key…", "Naciśnij…") : p.cut(Binds.label(key), 10, true, 112 * k), wait ? Look.accent() : 0, () -> listen(a, mapping));
        return y + ROW;
    }

    private float option(Pen p, float x, float y, float room, Opt o) {
        float cw = Math.min(190, room * 0.42f), right = x + room - 10, mid = y + (ROW - 5) / 2;
        row(p, x, y, room, o.name(), o.about(), o.kind == Opt.Kind.TOGGLE ? 30 : cw);
        switch (o.kind) {
            case TOGGLE -> {
                toggle(p, right - 26, mid - 7, o.on());
                spot("opt:" + o.id, x, y, room, ROW - 5, () -> o.set(o.on() ? 0 : 1));
            }
            case SLIDER -> {
                float sw = cw - 46, l = right - cw, part = (o.v - o.min) / (float) (o.max - o.min);
                box(p, l, mid - 2, sw, 4, 2, 0x30FFFFFF);
                box(p, l, mid - 2, Math.max(4, sw * part), 4, 2, Look.accent());
                box(p, l + (sw - 12) * part, mid - 6, 12, 12, 6, 0xFFFFFFFF);
                p.text(o.show(), sx(right) - p.width(o.show(), 10, true), sy(mid), 10, true, Look.TEXT);
                spot("opt:" + o.id, l - 6, mid - 12, sw + 12, 24, null, null,
                    (fx, fy) -> o.set(o.min + Math.round((float) (Math.clamp((fx * (sw + 12) - 12) / (sw - 12), 0, 1) * (o.max - o.min)) / o.step) * o.step));
            }
            case CHOICE -> {
                float l = right - cw;
                button(p, "prev:" + o.id, l, mid - 11, 22, 22, null, "←", 0, () -> o.set(o.v == 0 ? o.max : o.v - 1));
                button(p, "next:" + o.id, right - 22, mid - 11, 22, 22, null, "→", 0, () -> o.set(o.v == o.max ? 0 : o.v + 1));
                p.center(p.cut(o.show(), 9.5f, true, (cw - 50) * k), sx(l + cw / 2), sy(mid), 9.5f, true, Look.TEXT);
            }
            case COLOR -> colorButton(p, "opt:" + o.id, right - 92, mid - 11, o.v, o.name(), o::set);
        }
        return y + ROW;
    }

    private void colorButton(Pen p, String id, float x, float y, int color, String name, IntConsumer set) {
        box(p, x, y, 92, 22, 7, over(x, y, 92, 22) ? 0x40FFFFFF : 0x1FFFFFFF);
        box(p, x + 4, y + 4, 14, 14, 4, 0x60FFFFFF);
        box(p, x + 5, y + 5, 12, 12, 3, color);
        p.text(Opt.hex(color), sx(x + 25), sy(y + 11), 10, true, Look.TEXT);
        spot(id, x, y, 92, 22, () -> pick(color, name, set));
    }

    private void look(Pen p) {
        header(p, t("Look", "Wygląd"), t("Colors and appearance of this menu and the add-ons", "Kolory i wygląd tego menu oraz dodatków"), false);
        float left = SIDE + 14, room = w - left - 18, y = begin(p, 52);
        y = bind(p, left, y, room, null, Zorza.menuKey);
        for (Opt o : Look.ALL) y = option(p, left, y, room, o);
        p.text(t("For all add-ons on screen at once", "Dla wszystkich dodatków na ekranie naraz"), sx(left + 2), sy(y + 12), 10, true, Look.MUTED);
        y += 24;
        for (Opt o : shared()) y = option(p, left, y, room, o);
        button(p, "reset", left, y + 6, 150, 24, null, t("Restore defaults", "Przywróć domyślne"), 0, ZorzaScreen::resetAll);
        end(p, 52, y + 36);
    }

    /** Ustawienia, które zmieniają wszystkie dodatki na ekranie naraz. */
    static List<Opt> shared() { return Addon.FPS.opts.stream().map(o -> o.linked(v -> Addon.ALL.stream().filter(a -> a.visible).forEach(a -> a.opt(o.id).set(v)))).toList(); }

    static void resetAll() {
        Look.ALL.forEach(Opt::reset);
        Addon.ALL.stream().filter(a -> a.visible).forEach(Addon::resetLook);
        Classic.reset();
    }

    // ------------------------------------------------------------ okienko koloru

    private void pick(int color) {
        float[] c = Color.RGBtoHSB(color >> 16 & 255, color >> 8 & 255, color & 255, null);
        if (c[1] > 0 && c[2] > 0) hue = c[0];
        sat = c[1];
        val = c[2];
    }

    private int picked() { return 0xFF000000 | Color.HSBtoRGB(hue, sat, val); }

    private void choose(float h, float s, float v) {
        hue = Math.clamp(h, 0, 0.9999f);
        sat = s;
        val = v;
        field = null;
        picking.accept(picked());
    }

    private void picker(Pen p) {
        spots.clear();
        p.g.nextStratum();
        p.rect(0, 0, p.width, p.height, 0x80000000);
        float pw = 264, ph = 236, x = (w - pw) / 2, y = (h - ph) / 2, s = 132;
        spots.add(new Spot("outside", 0, 0, p.width, p.height, this::closePicker, null, null));
        box(p, x - 1, y - 1, pw + 2, ph + 2, 13, 0x40FFFFFF);
        box(p, x, y, pw, ph, 12, 0xFF10152A);
        spot("panel", x, y, pw, ph, () -> field = null);
        p.text(pickName, sx(x + 14), sy(y + 18), 12, true, Look.TEXT);

        // nasycenie w poziomie, jasność w pionie
        int sxp = Math.round(sx(x + 14)), syp = Math.round(sy(y + 34)), size = Math.round(s * k), step = Math.max(1, size / 160);
        for (int i = 0; i < size; i += step) p.g.fillGradient(sxp + i, syp, Math.min(sxp + size, sxp + i + step), syp + size, 0xFF000000 | Color.HSBtoRGB(hue, i / (float) size, 1), 0xFF000000);
        float hx = x + 14 + s * sat, hy = y + 34 + s * (1 - val);
        box(p, hx - 6, hy - 6, 12, 12, 6, 0xFFFFFFFF);
        box(p, hx - 4.5f, hy - 4.5f, 9, 9, 4.5f, picked());
        spot("square", x + 14, y + 34, s, s, null, null, (fx, fy) -> choose(hue, (float) Math.clamp(fx, 0, 1), (float) Math.clamp(1 - fy, 0, 1)));

        int bar = Math.round(sx(x + 156)), bw = Math.round(14 * k);
        for (int i = 0; i < size; i += step) p.g.fill(bar, syp + i, bar + bw, Math.min(syp + size, syp + i + step), 0xFF000000 | Color.HSBtoRGB(i / (float) size, 1, 1));
        box(p, x + 153, y + 34 + s * hue - 2, 20, 4, 2, 0xFFFFFFFF);
        spot("hue", x + 153, y + 34, 20, s, null, null, (fx, fy) -> choose((float) fy, sat, val));

        box(p, x + 184, y + 34, 66, 34, 8, picked());
        p.text("HEX", sx(x + 184), sy(y + 82), 9, true, Look.MUTED);
        input(p, "hex", x + 184, y + 92, 66, null, Opt.hex(picked()), "#RRGGBB", 7, c -> c == '#' || c < 128 && Character.digit(c, 16) >= 0, text -> {
            Integer c = Opt.parse(text);
            if (c == null || text.replace("#", "").length() != 6) return;
            pick(c);
            picking.accept(c);
        });
        button(p, "done", x + 184, y + 142, 66, 24, null, t("Done", "Gotowe"), Look.accent(), this::closePicker);
        for (int i = 0; i < Look.COLORS.length; i++) {
            int c = Look.COLORS[i];
            float cx = x + 14 + i * 24;
            box(p, cx - 1, y + 185, 20, 20, 6, 0x50FFFFFF);
            box(p, cx, y + 186, 18, 18, 5, c);
            spot("color:" + i, cx - 1, y + 185, 20, 20, () -> {
                field = null;
                pick(c);
                picking.accept(c);
            });
        }
        p.text(t("Pick, or type a code such as #3DDC97", "Wybierz albo wpisz kod, np. #3DDC97"), sx(x + 14), sy(y + 221), 8.5f, false, Look.MUTED);
    }

    private void closePicker() {
        picking = null;
        field = null;
        Ways.save();
    }

    // ------------------------------------------------------------ waypointy

    private void ways(Pen p) {
        boolean world = minecraft.player != null;
        header(p, t("Waypoints", "Waypointy"), world ? Ways.LIST.size() + "/" + Ways.MAX + t(" in this world", " w tym świecie") : t("Enter a world to add places", "Wejdź do świata, żeby dodać miejsca"), false);
        float left = SIDE + 14, room = w - left - 18;
        button(p, "ways:settings", w - 46, 16, 28, 24, "gear", "", 0, () -> {
            open = Addon.WAYPOINTS;
            go(Page.ADDON);
        });
        if (world) button(p, "ways:add", w - 176, 16, 124, 24, "plus", t("Add here", "Dodaj tutaj"), Look.accent(), this::addWay);
        float y = begin(p, 52);
        if (Ways.LIST.isEmpty()) {
            p.text(world ? t("No places yet. Stand somewhere and press “Add here”.", "Nie ma jeszcze żadnych miejsc. Stań gdzieś i kliknij „Dodaj tutaj”.") : "", sx(left + 4), sy(y + 14), 10, false, Look.MUTED);
            y += 24;
        }
        String here = Ways.here();
        for (Ways.Way a : List.copyOf(Ways.LIST)) {
            boolean over = over(left, y, room, 42);
            box(p, left, y, room, 42, 9, over ? 0x1CFFFFFF : 0x0FFFFFFF);
            box(p, left + 10, y + 10, 22, 22, 11, a.on ? a.color : Pen.alpha(a.color, 0.35));
            Ways.symbol(p, a, a.icon, sx(left + 21), sy(y + 21), 11 * k, Pen.on(a.color));
            p.text(p.cut(a.name, 11, true, (room - 180) * k), sx(left + 42), sy(y + 15), 11, true, a.on ? Look.TEXT : Look.MUTED);
            String info = a.x + "  " + a.y + "  " + a.z + "   " + Ways.dimension(a.dimension) + (a.dimension.equals(here) ? "   " + Math.round(Ways.distance(a)) + " m" : "");
            p.text(p.cut(info, 9, false, (room - 180) * k), sx(left + 42), sy(y + 30), 9, false, Look.MUTED);
            Runnable edit = () -> edit(a);
            spot("way:" + a.name, left, y, room, 42, edit);
            toggle(p, left + room - 36, y + 14, a.on);
            spot("way:on:" + a.name, left + room - 42, y + 6, 38, 30, () -> {
                a.on = !a.on;
                Ways.save();
            });
            boolean sure = deleting == a;
            button(p, "way:delete:" + a.name, left + room - (sure ? 122 : 74), y + 9, sure ? 76 : 28, 24, "trash", sure ? t("Sure?", "Na pewno?") : "", sure ? Look.DANGER : 0, () -> delete(a));
            y += 48;
        }
        end(p, 52, y);
    }

    private void delete(Ways.Way a) {
        if (deleting != a) {
            deleting = a;
            return;
        }
        deleting = null;
        Ways.LIST.remove(a);
        Ways.save();
        if (page == Page.WAY) back();
    }

    private void way(Pen p) {
        Ways.Way a = way;
        header(p, a.name.isEmpty() ? t("Waypoint", "Waypoint") : a.name, Ways.dimension(a.dimension), true);
        float left = SIDE + 14, room = w - left - 18, y = begin(p, 52);
        row(p, left, y, room, t("Name", "Nazwa"), t("Shown next to the marker", "Widoczna przy znaczniku"), 180);
        input(p, "way:name", left + room - 188, y + 8, 180, null, a.name, t("Name", "Nazwa"), Ways.NAME, c -> c != '§', s -> a.name = Ways.clean(s));
        y += ROW;
        row(p, left, y, room, t("Coordinates", "Współrzędne"), "X  Y  Z", 210);
        number(p, "way:x", left + room - 210, y + 8, a.x, v -> a.x = v);
        number(p, "way:y", left + room - 139, y + 8, a.y, v -> a.y = v);
        number(p, "way:z", left + room - 68, y + 8, a.z, v -> a.z = v);
        y += ROW;
        row(p, left, y, room, t("Color", "Kolor"), t("Color of the marker", "Kolor znacznika"), 100);
        colorButton(p, "way:color", left + room - 102, y + 8, a.color, t("Color", "Kolor"), c -> a.color = c);
        y += ROW;
        y += icons(p, a, left, y, room);
        row(p, left, y, room, t("Visible", "Widoczny"), t("Shows the marker in the world", "Pokazuje znacznik w świecie"), 30);
        toggle(p, left + room - 36, y + 12, a.on);
        spot("way:on", left, y, room, ROW - 5, () -> a.on = !a.on);
        y += ROW;
        boolean sure = deleting == a;
        button(p, "way:copy", left, y + 6, 150, 24, null, t("Copy coordinates", "Kopiuj współrzędne"), 0, () -> minecraft.keyboardHandler.setClipboard(a.x + " " + a.y + " " + a.z));
        button(p, "way:delete", left + room - 130, y + 6, 130, 24, "trash", sure ? t("Sure?", "Na pewno?") : t("Delete", "Usuń"), sure ? Look.DANGER : 0, () -> delete(a));
        end(p, 52, y + 36);
    }

    /** Ikonki do wyboru; w wąskim oknie przechodzą do następnego rzędu. Zwraca zajętą wysokość. */
    private float icons(Pen p, Ways.Way a, float left, float y, float room) {
        int columns = Math.max(1, (int) ((room - 16) / 33)), rows = (Ways.ICONS.size() + columns - 1) / columns;
        float high = 34 + rows * 33;
        box(p, left, y, room, high, 9, 0x0FFFFFFF);
        p.text(t("Icon", "Ikonka"), sx(left + 12), sy(y + 16), 10.5f, true, Look.TEXT);
        for (int i = 0; i < Ways.ICONS.size(); i++) {
            String icon = Ways.ICONS.get(i);
            float x = left + 10 + i % columns * 33, top = y + 28 + i / columns * 33;
            boolean on = a.icon.equals(icon), over = over(x, top, 28, 28);
            box(p, x, top, 28, 28, 8, on ? a.color : over ? 0x40FFFFFF : 0x1AFFFFFF);
            Ways.symbol(p, a, icon, sx(x + 14), sy(top + 14), 12 * k, on ? Pen.on(a.color) : Look.TEXT);
            spot("way:icon:" + icon, x, top, 28, 28, () -> {
                a.icon = icon;
                Ways.save();
            });
        }
        return high + 5;
    }

    private void number(Pen p, String id, float x, float y, int value, IntConsumer set) {
        input(p, id, x, y, 64, null, "" + value, "0", 9, c -> c >= '0' && c <= '9' || c == '-', s -> {
            try {
                set.accept(Ways.coordinate(Integer.parseInt(s)));
            } catch (NumberFormatException ignored) {
                // niedokończona liczba: zostaje poprzednia
            }
        });
    }

    // ------------------------------------------------------------ układanie na ekranie

    private List<Place> places() { return Addon.ALL.stream().filter(a -> a.visible).map(a -> new Place(a, a.x, a.y, a.opt("size").v)).toList(); }

    private void remember() {
        undo.push(places());
        while (undo.size() > 50) undo.removeLast();
    }

    private void undo() {
        if (undo.isEmpty()) return;
        for (Place a : undo.pop()) {
            a.addon.x = a.x;
            a.addon.y = a.y;
            a.addon.opt("size").set(a.size);
        }
        Config.save();
    }

    private Addon under(Pen p) {
        for (Addon a : Addon.ALL.reversed()) {
            if (!a.visible || !a.on) continue;
            float x = a.left(p), y = a.top(p);
            if (mx >= x && mx < x + a.width(p) && my >= y && my < y + a.height(p)) return a;
        }
        return null;
    }

    /** Przesuwa trzymany dodatek; blisko krawędzi, środka lub innego dodatku sam się wyrównuje. Shift to wyłącza. */
    private void move(Pen p) {
        moved.pen(p);
        float mw = moved.width(p), mh = moved.height(p), near = 9 * p.gui;
        double x = mx - grabX, y = my - grabY;
        guideX = guideY = -1;
        if (Look.SNAP.on() && !InputConstants.isKeyDown(InputConstants.KEY_LSHIFT)) {
            float edge = EDGE * p.gui;
            List<float[]> xs = new ArrayList<>(List.of(new float[]{edge, edge}, new float[]{p.width - edge - mw, p.width - edge}, new float[]{(p.width - mw) / 2, p.width / 2f}));
            List<float[]> ys = new ArrayList<>(List.of(new float[]{edge, edge}, new float[]{p.height - edge - mh, p.height - edge}, new float[]{(p.height - mh) / 2, p.height / 2f}));
            // krawędzie i środek ekranu mają pierwszeństwo przed innymi dodatkami
            float[] bx = closest(xs, x, near), by = closest(ys, y, near);
            xs.clear();
            ys.clear();
            for (Addon a : Addon.ALL) {
                if (a == moved || !a.visible || !a.on) continue;
                float ax = a.left(p), ay = a.top(p), aw = a.width(p), ah = a.height(p), gap = 3 * p.gui;
                if (aw <= 0 || ah <= 0) continue;
                xs.addAll(List.of(new float[]{ax, ax}, new float[]{ax + aw - mw, ax + aw}, new float[]{ax + (aw - mw) / 2, ax + aw / 2}, new float[]{ax + aw + gap, ax + aw + gap}, new float[]{ax - gap - mw, ax - gap}));
                ys.addAll(List.of(new float[]{ay, ay}, new float[]{ay + ah - mh, ay + ah}, new float[]{ay + (ah - mh) / 2, ay + ah / 2}, new float[]{ay + ah + gap, ay + ah + gap}, new float[]{ay - gap - mh, ay - gap}));
            }
            if (bx == null) bx = closest(xs, x, near * 0.7f);
            if (by == null) by = closest(ys, y, near * 0.7f);
            if (bx != null) {
                x = bx[0];
                guideX = bx[1];
            }
            if (by != null) {
                y = by[0];
                guideY = by[1];
            }
        }
        moved.moveTo(p, x, y);
    }

    private static float[] closest(List<float[]> list, double at, float near) {
        float[] best = null;
        for (float[] a : list) if (Math.abs(a[0] - at) < near && (best == null || Math.abs(a[0] - at) < Math.abs(best[0] - at))) best = a;
        return best;
    }

    /** Łapie róg dodatku: {lewy czy prawy, górny czy dolny} jako -1 albo 1. Wybrany dodatek ma pierwszeństwo. */
    private Grip grip(Pen p) {
        List<Addon> order = new ArrayList<>(Addon.ALL.reversed());
        if (chosen != null) order.addFirst(chosen);
        float near = 5 * p.gui;
        for (Addon a : order) {
            if (!a.visible || !a.on) continue;
            float x = a.left(p), y = a.top(p), aw = a.width(p), ah = a.height(p);
            if (aw <= 0 || ah <= 0) continue;
            for (int sx = -1; sx <= 1; sx += 2)
                for (int sy = -1; sy <= 1; sy += 2) {
                    double dx = (mx - (sx < 0 ? x : x + aw)) * sx, dy = (my - (sy < 0 ? y : y + ah)) * sy;
                    // na zewnątrz łapie dalej niż w środku, żeby mały dodatek dało się też przesunąć
                    if (dx < near && dx > -near / 2 && dy < near && dy > -near / 2)
                        return new Grip(a, sx, sy, sx < 0 ? x + aw : x, sy < 0 ? y + ah : y, aw, ah, a.opt("size").v, mx - (sx < 0 ? x : x + aw), my - (sy < 0 ? y : y + ah));
                }
        }
        return null;
    }

    /** Zmienia wielkość tak, żeby róg szedł za myszką, a przeciwny stał w miejscu. */
    private void stretch(Pen p) {
        Grip r = resizing;
        double x = (mx - r.offX - r.x) * r.sx, y = (my - r.offY - r.y) * r.sy;
        double part = (x * r.w + y * r.h) / (r.w * r.w + r.h * r.h);
        r.a.opt("size").set((int) Math.round(r.size * part));
        r.a.pen(p);
        r.a.moveTo(p, r.sx < 0 ? r.x - r.a.width(p) : r.x, r.sy < 0 ? r.y - r.a.height(p) : r.y);
    }

    private void placing(Pen p) {
        if (moved != null) move(p);
        if (resizing != null) stretch(p);
        boolean busy = moved != null || resizing != null;
        boolean onPanel = !busy && dragging == null && (inside(bar) || chosen != null && inside(card));
        Grip grip = busy || onPanel || dragging != null ? null : grip(p);
        Addon over = busy ? (moved != null ? moved : resizing.a) : onPanel || dragging != null ? null : grip != null ? grip.a : under(p);
        List<float[]> taken = new ArrayList<>();
        for (Addon a : Addon.ALL) {
            if (!a.visible || !a.on) continue;
            float aw = a.width(a.pen(p)), ah = a.height(p), x = a.left(p), y = a.top(p);
            if (aw <= 0 || ah <= 0) continue;
            taken.add(new float[]{x, y, aw, ah});
            boolean main = a == chosen || a == over;
            p.frame(x, y, aw, ah, main ? Look.accent() : 0x60FFFFFF);
            if (!main || moved == a) continue;
            float d = Math.max(5, 4 * p.gui);
            for (int i = 0; i < 4; i++) {
                float cx = i % 2 == 0 ? x : x + aw, cy = i < 2 ? y : y + ah;
                p.round(cx - d / 2 - 1, cy - d / 2 - 1, d + 2, d + 2, d / 2 + 1, 0xFF0A0D18);
                p.round(cx - d / 2, cy - d / 2, d, d, d / 2, Look.accent());
            }
        }
        p.u = k;
        p.smooth = true;
        Grip held = resizing != null ? resizing : grip;
        if (held != null) p.g.requestCursor(CursorTypes.CROSSHAIR);
        else if (over != null) p.g.requestCursor(CursorTypes.RESIZE_ALL);

        float line = Math.max(1, p.gui / 2);
        if (moved != null) {
            // środek ekranu widać przez cały czas przeciągania, a linia, do której dodatek się przykleił, jest mocna
            if (Look.SNAP.on()) {
                p.rect(p.width / 2f - line / 2, 0, line, p.height, 0x38FFFFFF);
                p.rect(0, p.height / 2f - line / 2, p.width, line, 0x38FFFFFF);
            }
            if (guideX >= 0) p.rect(guideX - line, 0, 2 * line, p.height, Look.accent());
            if (guideY >= 0) p.rect(0, guideY - line, p.width, 2 * line, Look.accent());
        }
        if (resizing != null) {
            String s = resizing.a.opt("size").show();
            float tw = p.width(s, 11, true) + 14 * k, tx = (float) Math.clamp(mx + 12 * k, 0, p.width - tw), ty = (float) Math.clamp(my + 12 * k, 0, p.height - 20 * k);
            p.round(tx, ty, tw, 20 * k, 7 * k, 0xF00B0F1D);
            p.text(s, tx + 7 * k, ty + 10 * k, 11, true, Look.accent());
        }
        if (busy) return; // podczas przeciągania nic nie zasłania ekranu
        tools(p, taken);
        if (chosen != null) card(p);
    }

    private boolean inside(float[] r) { return mx >= r[0] && mx < r[0] + r[2] && my >= r[1] && my < r[1] + r[3]; }

    /** Pasek z przyciskami; staje tam, gdzie nie zasłania żadnego dodatku. */
    private void tools(Pen p, List<float[]> taken) {
        float pw = 344, ph = 62, x = Math.round((p.width - pw * k) / 2), y = 0;
        for (float part : new float[]{0.82f, 0.5f, 0.3f, 0.66f, 0.12f}) {
            float top = Math.round(p.height * part - ph * k / 2);
            if (y == 0) y = top;
            if (taken.stream().noneMatch(a -> a[0] < x + pw * k && a[0] + a[2] > x && a[1] < top + ph * k && a[1] + a[3] > top)) {
                y = top;
                break;
            }
        }
        ox = x;
        oy = y;
        bar = new float[]{x, y, pw * k, ph * k};
        box(p, 0, 0, pw, ph, 14, 0xF00B0F1D);
        p.center(p.cut(t("Drag to move. Pull a corner or use the wheel to resize.", "Przeciągnij, żeby przesunąć. Wielkość zmienia róg albo kółko myszy."), 8.5f, false, (pw - 16) * k), sx(pw / 2), sy(14), 8.5f, false, Look.MUTED);
        button(p, "place:undo", 10, 27, 62, 25, null, t("Undo", "Cofnij"), 0, this::undo);
        button(p, "place:reset", 77, 27, 100, 25, null, t("Default layout", "Układ domyślny"), 0, () -> {
            remember();
            Addon.ALL.stream().filter(a -> a.visible).forEach(Addon::resetPlace);
        });
        p.text(t("Snap", "Magnes"), sx(184), sy(39.5f), 9.5f, true, Look.SNAP.on() ? Look.TEXT : Look.MUTED);
        toggle(p, 228, 32.5f, Look.SNAP.on());
        spot("place:snap", 180, 27, 78, 25, () -> Look.SNAP.set(Look.SNAP.on() ? 0 : 1));
        button(p, "place:done", 263, 27, 71, 25, null, t("Done", "Gotowe"), Look.accent(), () -> go(Page.HUD));
    }

    /** Karta tuż obok wybranego dodatku: wielkość, ustawienia i ukrycie. */
    private void card(Pen p) {
        Addon a = chosen;
        float pw = 214, ph = 124, gap = 9 * k;
        if (dragging == null) { // podczas ruszania suwakiem karta stoi, choć dodatek rośnie
            a.pen(p);
            float x = a.left(p), y = a.top(p), aw = a.width(p), ah = a.height(p);
            p.u = k;
            p.smooth = true;
            float cx = Math.clamp(x + aw / 2 - pw * k / 2, 4 * k, Math.max(4 * k, p.width - pw * k - 4 * k));
            float cy = y + ah + gap + ph * k < p.height ? y + ah + gap : y - gap - ph * k;
            card = new float[]{Math.round(cx), Math.round(Math.clamp(cy, 4 * k, Math.max(4 * k, p.height - ph * k - 4 * k))), pw * k, ph * k};
        }
        ox = card[0];
        oy = card[1];
        box(p, -1, -1, pw + 2, ph + 2, 13, 0x40FFFFFF);
        box(p, 0, 0, pw, ph, 12, 0xFF10152A);
        spot("place:card", 0, 0, pw, ph, () -> {});
        p.text(p.cut(a.name(), 11, true, (pw - 106) * k), sx(12), sy(18), 11, true, Look.TEXT);
        button(p, "place:settings", pw - 92, 7, 26, 22, "gear", "", 0, () -> {
            page = Page.HUD;
            open = a;
            go(Page.ADDON);
        });
        button(p, "place:hide", pw - 61, 7, 52, 22, null, t("Hide", "Ukryj"), 0, () -> {
            a.on = false;
            chosen = null;
        });
        // mały ekran z dziewięcioma miejscami
        float gx = 12, gy = 64, gw = 78, gh = 48;
        box(p, gx - 1, gy - 1, gw + 2, gh + 2, 6, 0x30FFFFFF);
        box(p, gx, gy, gw, gh, 5, 0xFF0A0D18);
        for (int i = 0; i < 9; i++) {
            int column = i % 3, line = i / 3;
            float cx = gx + 3 + column * 24.5f, cy = gy + 3 + line * 14.5f;
            box(p, cx, cy, 23, 13, 3, over(cx, cy, 23, 13) ? Look.accent() : 0x2CFFFFFF);
            spot("place:at:" + column + ":" + line, cx, cy, 23, 13, () -> put(a, column, line));
        }
        button(p, "place:center:x", 98, 64, 106, 22, null, t("Center across", "Środek w poziomie"), 0, () -> {
            remember();
            a.x = 0.5;
        });
        button(p, "place:center:y", 98, 90, 106, 22, null, t("Center down", "Środek w pionie"), 0, () -> {
            remember();
            a.y = 0.5;
        });
        Opt o = a.opt("size");
        float l = 12, sw = pw - 68, mid = 46, part = (o.v - o.min) / (float) (o.max - o.min);
        box(p, l, mid - 2, sw, 4, 2, 0x30FFFFFF);
        box(p, l, mid - 2, Math.max(4, sw * part), 4, 2, Look.accent());
        box(p, l + (sw - 12) * part, mid - 6, 12, 12, 6, 0xFFFFFFFF);
        p.text(o.show(), sx(pw - 10) - p.width(o.show(), 11, true), sy(mid), 11, true, Look.TEXT);
        spot("place:size", l - 6, mid - 12, sw + 12, 24, null, null, (fx, fy) -> o.set(o.min + Math.round((float) (Math.clamp((fx * (sw + 12) - 12) / (sw - 12), 0, 1) * (o.max - o.min)) / o.step) * o.step));
    }

    /** Ustawia dodatek w jednym z dziewięciu miejsc ekranu; zajęte miejsce omija, przesuwając się w stronę środka. */
    private void put(Addon a, int column, int line) {
        remember();
        measure(p -> {
            float w = a.width(a.pen(p)), h = a.height(p), edge = EDGE * p.gui, gap = 3 * p.gui;
            float x = column == 0 ? edge : column == 1 ? (p.width - w) / 2 : p.width - edge - w;
            // na dole pośrodku gra ma pasek przedmiotów, serca i napisy
            float start = line == 0 ? edge : line == 1 ? (p.height - h) / 2 : p.height - h - (column == 1 ? 62 * p.gui : edge), y = start;
            for (int i = 0; i < 40; i++) {
                float top = y;
                Addon other = Addon.ALL.stream().filter(b -> b != a && b.visible && b.on && b.width(b.pen(p)) > 0 && b.height(p) > 0
                    && b.left(p) < x + w && b.left(p) + b.width(p) > x && b.top(p) < top + h && b.top(p) + b.height(p) > top).findFirst().orElse(null);
                if (other == null) break;
                y = line == 2 ? other.top(p) - gap - h : other.top(p) + other.height(p) + gap;
            }
            a.pen(p);
            a.moveTo(p, x, y < 0 || y + h > p.height ? start : y);
            return null;
        });
    }

    private void resize(Addon a, int by) {
        remember();
        a.opt("size").set(a.opt("size").v + by);
    }

    // ------------------------------------------------------------ myszka i klawisze

    private void aim(double x, double y) {
        mx = x * scale();
        my = y * scale();
    }

    /** Pióro tylko do mierzenia, poza rysowaniem klatki. */
    private <T> T measure(Function<Pen, T> f) {
        Addon.sample = true;
        try (Pen p = new Pen(new GuiGraphicsExtractor(minecraft, new GuiRenderState(), 0, 0))) {
            return f.apply(p);
        } finally {
            Addon.sample = false;
        }
    }

    /** Dolny prawy róg wybranego dodatku, w jednostkach gry. Używane przez test moda. */
    public double[] corner() { return measure(p -> new double[]{(chosen.left(p) + chosen.width(p)) / scale(), (chosen.top(p) + chosen.height(p)) / scale()}); }

    /** Środek miejsca o podanej nazwie, w jednostkach gry. Używane przez test moda. */
    public double[] where(String id) {
        for (Spot s : spots.reversed()) if (s.id.equals(id)) return new double[]{(s.x + s.w / 2) / scale(), (s.y + s.h / 2) / scale(), s.w / scale(), s.h / scale()};
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        aim(e.x(), e.y());
        if (listening) {
            if (e.isLeftMouse() || e.isRightMouse()) listening = false; // kliknięcie obok rezygnuje
            else heard(InputConstants.Type.MOUSE.getOrCreate(e.button()));
            return true;
        }
        boolean windows = windows();
        for (Spot s : spots.reversed()) {
            if (!s.has(mx, my) || !e.isLeftMouse() && !(e.isRightMouse() && s.right != null)) continue;
            if (!s.id.equals(field == null ? "" : field.id)) field = null;
            if (e.isRightMouse()) s.right.run();
            else if (s.drag != null) {
                if (s.id.equals("place:size")) remember();
                dragging = s;
                s.drag.to((mx - s.x) / s.w, (my - s.y) / s.h);
            } else s.click.run();
            if (windows && !Classic.on()) go(Page.LOOK); // wybrany drugi styl: zostajemy przy tym samym ustawieniu
            Config.save();
            return true;
        }
        field = null;
        if (page != Page.PLACING) return true;
        Grip grip = e.isLeftMouse() ? measure(this::grip) : null;
        if (grip != null) {
            remember();
            resizing = grip;
            chosen = grip.a;
            return true;
        }
        Addon a = measure(this::under);
        if (twice && a != null && a == chosen) {
            page = Page.HUD;
            open = a;
            go(Page.ADDON);
            return true;
        }
        chosen = a;
        if (a == null) return true;
        remember();
        if (e.isRightMouse()) a.resetPlace();
        else if (e.isLeftMouse()) measure(p -> {
            grabX = mx - a.left(p);
            grabY = my - a.top(p);
            return moved = a;
        });
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        aim(e.x(), e.y());
        if (dragging != null) dragging.drag.to((mx - dragging.x) / dragging.w, (my - dragging.y) / dragging.h);
        if (moved != null) measure(p -> {
            move(p);
            return null;
        });
        if (resizing != null) measure(p -> {
            stretch(p);
            return null;
        });
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if ((moved != null || resizing != null) && !undo.isEmpty() && undo.peek().equals(places())) undo.pop(); // samo kliknięcie, bez ruchu
        if (dragging != null || moved != null || resizing != null) Config.save();
        resizing = null;
        dragging = null;
        moved = null;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sideways, double v) {
        aim(x, y);
        if (picking != null || v == 0) return true;
        if (windows()) {
            Classic.scroll(this, v);
            return true;
        }
        if (page != Page.PLACING) {
            scroll = Math.clamp(scroll - (float) v * 38, 0, scrollMax);
            return true;
        }
        Addon a = measure(this::under);
        if (a != null) resize(chosen = a, v > 0 ? 5 : -5);
        return true;
    }

    private void heard(InputConstants.Key key) {
        listening = false;
        // menu bez klawisza byłoby już nie do otwarcia
        if (key == InputConstants.UNKNOWN && listenKey == Zorza.menuKey) return;
        Binds.set(listenAddon, listenKey, key);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (listening) {
            if (!e.repeat()) heard(e.isEscape() ? InputConstants.UNKNOWN : InputConstants.getKey(e));
            return true;
        }
        if (field != null) {
            write(e);
            return true;
        }
        if (e.isEscape()) {
            if (picking != null) closePicker();
            else if (page == Page.ADDON || page == Page.WAY) back();
            else if (page == Page.PLACING) go(Page.HUD);
            else onClose();
            return true;
        }
        if (page == Page.PLACING) {
            if (e.key() == InputConstants.KEY_Z && e.hasControlDown()) undo();
            int step = e.hasShiftDown() ? 10 : 1, x = e.isLeft() ? -step : e.isRight() ? step : 0, y = e.isUp() ? -step : e.isDown() ? step : 0;
            if (chosen != null && (x != 0 || y != 0)) {
                if (!e.repeat()) remember();
                measure(p -> {
                    chosen.moveTo(p, chosen.left(p) + x, chosen.top(p) + y);
                    return null;
                });
                return true;
            }
        }
        if (!e.repeat() && Zorza.menuKey.matches(e)) {
            onClose();
            return true;
        }
        return super.keyPressed(e);
    }

    private void write(KeyEvent e) {
        if (e.isEscape() || e.isConfirmation()) {
            field = null;
            Ways.save();
        } else if (e.isPaste()) type(minecraft.keyboardHandler.getClipboard());
        else if (e.isSelectAll()) field.all = true;
        else if (e.isCopy()) minecraft.keyboardHandler.setClipboard(field.text);
        else if ((e.key() == InputConstants.KEY_BACKSPACE || e.key() == InputConstants.KEY_DELETE) && !field.text.isEmpty()) {
            field.text = field.all ? "" : field.text.substring(0, field.text.offsetByCodePoints(field.text.length(), -1));
            field.all = false;
            field.change.accept(field.text);
        }
    }

    private void type(String s) {
        StringBuilder out = new StringBuilder(field.all ? "" : field.text);
        s.codePoints().filter(c -> c >= ' ' && c != 127 && field.allowed.test(c)).forEach(c -> {
            if (out.length() + Character.charCount(c) <= field.max) out.appendCodePoint(c);
        });
        field.all = false;
        field.text = out.toString();
        field.change.accept(field.text);
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        if (field == null || listening) return false;
        type(e.codepointAsString());
        return true;
    }

    @Override
    public void removed() {
        typing(false);
        if (!quick || page != Page.WAYS && page != Page.WAY) last = new Last(page, from, open, way, search, scroll, listScroll, chosen, List.copyOf(undo));
        Config.save();
        Ways.save();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
