package pl.zorza.mod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

import static pl.zorza.mod.Zorza.t;

/** Menu pod prawym Shiftem: dodatki, ich wygląd i ustawianie na ekranie. */
public final class ZorzaScreen extends Screen {
    /** Wymiary menu w jego własnych jednostkach; na ekran przelicza je „k”, więc menu nie zależy od skali interfejsu gry. */
    public static final int W = 560, H = 356;
    private enum Page { ADDONS, LOOK, ADDON, PLACING }
    /** Miejsce, które reaguje na myszkę. „drag” dostaje położenie myszki w poziomie (0–1). */
    private record Spot(float x, float y, float w, float h, Runnable click, DoubleConsumer drag) {
        boolean has(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private Page page = Page.ADDONS;
    private Addon open;
    /** Zakładka „W grze” zamiast „Na ekranie” i pierwszy widoczny rząd kart. */
    private boolean game;
    private int row;
    private final List<Spot> spots = new ArrayList<>();
    private Spot dragging;
    private Addon moved;
    private double grabX, grabY, mx, my;
    private float k, ox, oy;

    public ZorzaScreen() { super(Component.literal("Zorza")); }

    private double scale() { return Math.max(1, minecraft.getWindow().getGuiScale()); }
    public static float scaleFor(int w, int h) { return Math.min(w * 0.94f / W, h * (h < 800 ? 0.92f : 0.74f) / H); }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        if (minecraft.level == null) Title.background(g); // otwarte z menu głównego
        if (page != Page.PLACING) extractBlurredBackground(g);
        g.fill(0, 0, width, height, page == Page.PLACING ? 0x40000000 : 0x66030409);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        mx = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow()) * scale();
        my = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow()) * scale();
        spots.clear();
        Addon.sample = true;
        if (page == Page.PLACING) Addon.drawAll(g);
        try (Pen p = new Pen(g)) {
            if (page == Page.PLACING) placing(p);
            else menu(p);
        } finally {
            Addon.sample = false;
        }
    }

    // ------------------------------------------------------------ klocki (współrzędne w jednostkach menu)

    private float sx(float x) { return ox + x * k; }
    private float sy(float y) { return oy + y * k; }
    private boolean over(float x, float y, float w, float h) { return dragging == null && mx >= sx(x) && mx < sx(x + w) && my >= sy(y) && my < sy(y + h); }
    private void spot(float x, float y, float w, float h, Runnable click) { spots.add(new Spot(sx(x), sy(y), w * k, h * k, click, null)); }
    private void box(Pen p, float x, float y, float w, float h, float r, int color) { p.round(sx(x), sy(y), w * k, h * k, r * k, color); }

    private void button(Pen p, float x, float y, float w, float h, String label, boolean main, Runnable click) {
        boolean over = over(x, y, w, h);
        box(p, x, y, w, h, 8, main ? over ? Pen.mix(Look.accent(), 0xFFFFFFFF, 0.2) : Look.accent() : over ? 0x40FFFFFF : 0x1FFFFFFF);
        p.center(label, sx(x + w / 2), sy(y + h / 2), 11, true, main ? Look.DARK : Look.TEXT);
        spot(x, y, w, h, click);
    }

    private void toggle(Pen p, float x, float y, boolean on) {
        box(p, x, y, 26, 14, 7, on ? Look.accent() : 0x38FFFFFF);
        box(p, on ? x + 14 : x + 2, y + 2, 10, 10, 5, on ? Look.DARK : 0xFFC9CFEA);
    }

    private void slider(Pen p, float y, String label, int min, int max, int step, IntSupplier get, IntConsumer set, IntFunction<String> show) {
        int v = get.getAsInt();
        float x = 210, w = 262, part = (v - min) / (float) (max - min);
        p.text(label, sx(36), sy(y), 11, false, Look.TEXT);
        box(p, x, y - 2.5f, w, 5, 2.5f, 0x30FFFFFF);
        box(p, x, y - 2.5f, Math.max(5, w * part), 5, 2.5f, Look.accent());
        box(p, x + (w - 12) * part, y - 6, 12, 12, 6, 0xFFFFFFFF);
        String s = show.apply(v);
        p.text(s, sx(W - 36) - p.width(s, 11, true), sy(y), 11, true, Look.TEXT);
        spots.add(new Spot(sx(x - 6), sy(y - 11), (w + 12) * k, 22 * k, null,
            f -> set.accept(Math.clamp(min + Math.round((float) ((Math.clamp((f * (w + 12) - 12) / (w - 12), 0, 1)) * (max - min)) / step) * step, min, max))));
    }

    private void colors(Pen p, float y, String label, int[] list, int chosen, IntConsumer set) {
        p.text(label, sx(36), sy(y), 11, false, Look.TEXT);
        for (int i = 0; i < Look.COLORS.length; i++) {
            int c = i;
            float x = 210 + i * 30;
            if (i == chosen) {
                box(p, x - 3, y - 12, 24, 24, 12, 0xFFFFFFFF);
                box(p, x - 1, y - 10, 20, 20, 10, 0xFF151A2C);
            }
            box(p, x + (i == chosen ? 1 : 0), y - (i == chosen ? 8 : 9), i == chosen ? 16 : 18, i == chosen ? 16 : 18, 9, list[i]);
            spot(x - 3, y - 12, 24, 24, () -> set.accept(c));
        }
    }

    // ------------------------------------------------------------ strony

    private void menu(Pen p) {
        k = scaleFor(p.width, p.height);
        ox = Math.round((p.width - W * k) / 2);
        oy = Math.round((p.height - H * k) / 2);
        p.u = k;
        double full = 1 - Look.clear / 100.0;
        p.round(ox, oy, W * k, H * k, 16 * k, Pen.alpha(0xFF0B0F1D, full), Pen.alpha(0xFF14122A, full));

        p.round(sx(16), sy(14), 26 * k, 26 * k, 8 * k, Look.accent(), Pen.mix(Look.accent(), 0xFF8B5CF6, 0.75));
        p.center("Z", sx(29), sy(27), 15, true, Look.DARK);
        if (page == Page.ADDON) {
            p.text(open.name(), sx(52), sy(27), 15, true, Look.TEXT);
            button(p, W - 104, 15, 88, 24, t("← Back", "← Wróć"), false, () -> page = Page.ADDONS);
            addon(p);
            return;
        }
        p.text("Zorza", sx(52), sy(27), 15, true, Look.TEXT);
        tab(p, W - 298, 96, t("On screen", "Na ekranie"), page == Page.ADDONS && !game, () -> show(false));
        tab(p, W - 198, 88, t("In game", "W grze"), page == Page.ADDONS && game, () -> show(true));
        tab(p, W - 106, 90, t("Look", "Wygląd"), page == Page.LOOK, () -> page = Page.LOOK);
        if (page == Page.LOOK) look(p);
        else addons(p);
    }

    private void show(boolean game) {
        page = Page.ADDONS;
        this.game = game;
        row = 0;
    }

    private void tab(Pen p, float x, float w, String label, boolean on, Runnable click) {
        box(p, x, 15, w, 24, 8, on ? 0x30FFFFFF : over(x, 15, w, 24) ? 0x18FFFFFF : 0);
        p.center(label, sx(x + w / 2), sy(27), 11, true, on ? Look.TEXT : Look.MUTED);
        spot(x, 15, w, 24, click);
    }

    private void addons(Pen p) {
        String about = t("Click to turn on or off. The gear opens settings.", "Kliknij, żeby włączyć lub wyłączyć. Kółko zębate otwiera ustawienia.");
        List<Addon> all = Addon.ALL.stream().filter(a -> a.visible != game).toList();
        int last = lastRow();
        row = Math.clamp(row, 0, last);
        for (int i = row * 4; i < Math.min(all.size(), row * 4 + 12); i++) {
            Addon a = all.get(i);
            float w = 126, h = 78, x = 16 + i % 4 * (w + 8), y = 52 + (i / 4 - row) * (h + 8);
            boolean over = over(x, y, w, h);
            if (over) about = a.about();
            box(p, x, y, w, h, 10, a.on ? Pen.alpha(Look.accent(), over ? 0.26 : 0.17) : over ? 0x20FFFFFF : 0x12FFFFFF);
            p.icon(a.id, sx(x + 10), sy(y + 10), 24 * k, a.on ? Look.accent() : Look.MUTED);
            toggle(p, x + w - 36, y + 12, a.on);
            p.text(p.cut(a.name(), 11, 84 * k), sx(x + 11), sy(y + 59), 11, true, a.on ? Look.TEXT : 0xFFC2C9E6);
            spot(x, y, w, h, () -> a.on = !a.on);
            if (a.gear()) {
                boolean gear = over(x + w - 30, y + h - 32, 26, 26);
                if (gear) about = t("Settings: ", "Ustawienia: ") + a.name();
                if (gear) box(p, x + w - 30, y + h - 32, 26, 26, 8, 0x28FFFFFF);
                p.icon("gear", sx(x + w - 25), sy(y + h - 27), 16 * k, gear ? Look.TEXT : Look.MUTED);
                spot(x + w - 30, y + h - 32, 26, 26, () -> {
                    open = a;
                    page = Page.ADDON;
                });
            }
        }
        p.text(p.cut(about, 10, 370 * k), sx(18), sy(332), 10, false, Look.MUTED);
        if (last > 0) {
            float part = 250f * 3 / (last + 3);
            boolean over = over(W - 15, 52, 14, 250) || dragging != null;
            box(p, W - 10, 52, 4, 250, 2, 0x18FFFFFF);
            box(p, W - 10, 52 + (250 - part) * row / last, 4, part, 2, over ? Look.TEXT : 0x80FFFFFF);
            spots.add(new Spot(sx(W - 15), sy(52), 14 * k, 250 * k, null, f -> row = Math.clamp(Math.round((my - sy(52 + part / 2)) / ((250 - part) * k) * last), 0, last)));
        }
        if (!game) button(p, W - 156, 319, 140, 26, t("Arrange on screen", "Ustaw na ekranie"), true, () -> page = Page.PLACING);
    }

    private int lastRow() { return Math.max(0, ((int) Addon.ALL.stream().filter(a -> a.visible != game).count() + 3) / 4 - 3); }

    private void addon(Pen p) {
        box(p, 16, 52, W - 32, 112, 12, 0x14FFFFFF);
        if (!open.visible) {
            special(p);
            bottom(p);
            return;
        }
        // podgląd w prawdziwym rozmiarze, zmniejszony tylko wtedy, gdy się nie mieści
        open.pen(p);
        float w = open.width(p), h = open.height(p);
        if (w > 0 && h > 0) {
            p.u *= Math.min(1, Math.min(96 * k / h, (W - 60) * k / w));
            open.paint(p, sx(W / 2f) - open.width(p) / 2, sy(108) - open.height(p) / 2);
        }
        p.u = k;
        p.smooth = true;
        if (w <= 0) p.center(t("You will see the preview in a world", "Podgląd zobaczysz w świecie"), sx(W / 2f), sy(108), 11, false, Look.MUTED);
        slider(p, 186, t("Background transparency", "Przezroczystość tła"), 0, 100, 5, () -> open.clear, v -> open.clear = v, v -> v + "%");
        slider(p, 216, t("Size", "Rozmiar"), 50, 200, 5, () -> open.size, v -> open.size = v, v -> v + "%");
        colors(p, 250, t("Text color", "Kolor tekstu"), Look.COLORS, open.color, v -> open.color = v);
        colors(p, 284, t("Background color", "Kolor tła"), BACKS, open.back, v -> open.back = v);
        bottom(p);
    }

    private static final int[] BACKS = java.util.stream.IntStream.range(0, Look.COLORS.length).map(i -> i == 0 ? 0xFF2A3048 : Look.back(i)).toArray();

    /** Ustawienia dodatków, które zmieniają samą grę. */
    private void special(Pen p) {
        int color = Pen.alpha(open.text(), 1 - open.clear / 100.0);
        if (open == Addon.ZOOM) {
            p.center(open.extra + "×", sx(W / 2f), sy(108), 40, true, Look.TEXT);
            slider(p, 200, t("Zoom strength", "Siła przybliżenia"), open.extraMin, open.extraMax, 1, () -> open.extra, v -> open.extra = v, v -> v + "×");
            p.text(open.about(), sx(36), sy(236), 10, false, Look.MUTED);
            return;
        }
        if (open == Addon.CROSSHAIR) {
            Addon.crosshair(p, sx(W / 2f), sy(108));
            String[] names = {t("Cross", "Krzyżyk"), t("Cross with dot", "Krzyżyk z kropką"), t("Dot", "Kropka"), t("Circle", "Kółko"), t("Letter T", "Litera T")};
            slider(p, 186, t("Shape", "Kształt"), 0, 4, 1, () -> open.extra, v -> open.extra = v, v -> (v + 1) + "/5");
            p.center(names[open.extra], sx(W / 2f), sy(152), 10, false, Look.MUTED);
        } else {
            float s = 64, x = W / 2f - s / 2, t = 1.6f * open.size / 100f;
            box(p, x, 76, s, s, 0, 0xFF6B8F4E);
            for (float[] r : new float[][]{{x, 76, s, t}, {x, 76 + s - t, s, t}, {x, 76 + t, t, s - 2 * t}, {x + s - t, 76 + t, t, s - 2 * t}}) box(p, r[0], r[1], r[2], r[3], 0, color);
        }
        float y = open == Addon.CROSSHAIR ? 216 : 190;
        slider(p, y, open == Addon.CROSSHAIR ? t("Size", "Rozmiar") : t("Thickness", "Grubość"), 50, 300, 10, () -> open.size, v -> open.size = v, v -> v + "%");
        slider(p, y + 32, t("Transparency", "Przezroczystość"), 0, 90, 5, () -> open.clear, v -> open.clear = v, v -> v + "%");
        colors(p, y + 66, t("Color", "Kolor"), Look.COLORS, open.color, v -> open.color = v);
    }

    private void bottom(Pen p) {
        button(p, 16, 319, 150, 26, t("Restore defaults", "Przywróć domyślne"), false, () -> {
            open.resetLook();
            open.resetPlace();
        });
        button(p, W - 156, 319, 140, 26, open.on ? t("Turn off", "Wyłącz") : t("Turn on", "Włącz"), !open.on, () -> open.on = !open.on);
    }

    private void look(Pen p) {
        slider(p, 76, t("Menu transparency", "Przezroczystość menu"), 0, 90, 5, () -> Look.clear, v -> Look.clear = v, v -> v + "%");
        colors(p, 108, t("Main color", "Kolor główny"), Look.COLORS, Look.accent, v -> Look.accent = v);
        p.text(t("Smooth font in the game", "Gładka czcionka w grze"), sx(36), sy(142), 11, false, Look.TEXT);
        toggle(p, 210, 135, Look.smooth);
        spot(206, 130, 34, 24, () -> Look.smooth = !Look.smooth);
        p.text(t("Zorza main menu", "Menu główne Zorzy"), sx(36), sy(172), 11, false, Look.TEXT);
        toggle(p, 210, 165, Look.title);
        spot(206, 160, 34, 24, () -> Look.title = !Look.title);
        box(p, 24, 194, W - 48, 1, 0, 0x20FFFFFF);
        p.text(t("For all add-ons at once", "Dla wszystkich dodatków naraz"), sx(36), sy(212), 11, true, Look.MUTED);
        slider(p, 242, t("Background transparency", "Przezroczystość tła"), 0, 100, 5, () -> Addon.FPS.clear, v -> Addon.ALL.stream().filter(a -> a.visible).forEach(a -> a.clear = v), v -> v + "%");
        slider(p, 276, t("Size", "Rozmiar"), 50, 200, 5, () -> Addon.FPS.size, v -> Addon.ALL.stream().filter(a -> a.visible).forEach(a -> a.size = v), v -> v + "%");
        button(p, 16, 319, 150, 26, t("Restore defaults", "Przywróć domyślne"), false, () -> {
            Look.reset();
            Addon.ALL.stream().filter(a -> a.visible).forEach(Addon::resetLook);
        });
    }

    private Addon under(Pen p) {
        for (Addon a : Addon.ALL.reversed()) {
            if (!a.visible || !a.on) continue;
            float x = a.left(p), y = a.top(p);
            if (mx >= x && mx < x + a.width(p) && my >= y && my < y + a.height(p)) return a;
        }
        return null;
    }

    private void placing(Pen p) {
        if (moved != null) moved.moveTo(p, mx - grabX, my - grabY);
        Addon over = moved != null ? moved : under(p);
        for (Addon a : Addon.ALL)
            if (a.visible && a.on) p.frame(a.left(p), a.top(p), a.width(p), a.height(p), a == over ? Look.accent() : 0x60FFFFFF);
        k = scaleFor(p.width, p.height);
        p.u = k;
        p.smooth = true;
        ox = Math.round((p.width - 330 * k) / 2);
        oy = Math.round(p.height / 2f - 48 * k);
        if (moved != null) return; // napis nie zasłania podczas przeciągania
        box(p, 0, 0, 330, 96, 14, 0xE60B0F1D);
        p.center(t("Drag the add-ons with the mouse", "Przeciągaj dodatki myszką"), sx(165), sy(20), 12, true, Look.TEXT);
        p.center(t("Wheel: size   Right click: default place", "Kółko: rozmiar   Prawy przycisk: domyślne miejsce"), sx(165), sy(40), 10, false, Look.MUTED);
        button(p, 105, 58, 120, 26, t("Done", "Gotowe"), true, () -> page = Page.ADDONS);
    }

    // ------------------------------------------------------------ myszka i klawisze

    private void aim(double x, double y) {
        mx = x * scale();
        my = y * scale();
    }

    /** Pióro tylko do mierzenia, poza rysowaniem klatki. */
    private <T> T measure(java.util.function.Function<Pen, T> f) {
        Addon.sample = true;
        try (Pen p = new Pen(new GuiGraphicsExtractor(minecraft, new net.minecraft.client.renderer.state.gui.GuiRenderState(), 0, 0))) {
            return f.apply(p);
        } finally {
            Addon.sample = false;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        aim(e.x(), e.y());
        if (e.isLeftMouse())
            for (Spot s : spots.reversed())
                if (s.has(mx, my)) {
                    if (s.click != null) {
                        s.click.run();
                        Config.save();
                    } else {
                        dragging = s;
                        s.drag.accept((mx - s.x) / s.w);
                    }
                    return true;
                }
        if (page != Page.PLACING) return true;
        Addon a = measure(this::under);
        if (a == null) return true;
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
        if (dragging != null) dragging.drag.accept((mx - dragging.x) / dragging.w);
        if (moved != null) measure(p -> {
            moved.moveTo(p, mx - grabX, my - grabY);
            return null;
        });
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (dragging != null || moved != null) Config.save();
        dragging = null;
        moved = null;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        aim(x, y);
        if (page == Page.ADDONS && v != 0) row = Math.clamp(row + (v > 0 ? -1 : 1), 0, lastRow());
        Addon a = page == Page.PLACING ? measure(this::under) : null;
        if (a != null && v != 0) a.size = Math.clamp(a.size + (v > 0 ? 5 : -5), 50, 200);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (e.isEscape() && page != Page.ADDONS && page != Page.LOOK) {
            page = Page.ADDONS;
            moved = null;
            dragging = null;
            return true;
        }
        if (!e.repeat() && Zorza.menuKey.matches(e)) {
            onClose();
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public void removed() { Config.save(); }

    @Override
    public boolean isPauseScreen() { return false; }
}
