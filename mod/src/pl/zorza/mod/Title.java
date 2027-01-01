package pl.zorza.mod;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * Wygląd menu głównego. Przyciski są prawdziwymi przyciskami gry (działają, blokują się i opisują jak zwykle),
 * tylko ustawionymi inaczej i narysowanymi po naszemu. Dzięki temu działają też przyciski dodane przez inne mody.
 */
public final class Title {
    private enum Kind { MAIN, HALF, ICON, LINK }
    private static final Map<AbstractWidget, Kind> KINDS = new WeakHashMap<>();
    private static final Identifier LAND = Identifier.fromNamespaceAndPath("zorza", "textures/land.png");
    private static final float[][] STARS = new float[140][3];
    private static Supplier<PlayerSkin> skin;
    static {
        Random r = new Random(4);
        for (float[] s : STARS) {
            s[0] = r.nextFloat();
            s[1] = r.nextFloat() * 0.62f;
            s[2] = r.nextFloat();
        }
    }

    private static String key(AbstractWidget w) { return w.getMessage().getContents() instanceof TranslatableContents c ? c.getKey() : ""; }

    private static Kind kind(AbstractWidget w) {
        return KINDS.computeIfAbsent(w, x -> {
            if (x instanceof PlainTextButton) return Kind.LINK;
            String key = key(x);
            if (key.equals("menu.options") || key.equals("menu.quit")) return Kind.HALF;
            return x.getWidth() <= 30 ? Kind.ICON : Kind.MAIN;
        });
    }

    /** Niebo, gwiazdy, zorza i góry. */
    static void background(GuiGraphicsExtractor g) {
        try (Pen p = new Pen(g)) {
            int w = p.width, h = p.height;
            double time = System.nanoTime() / 1e9;
            g.fillGradient(0, 0, w, h * 6 / 10, 0xFF050814, 0xFF0C1A33);
            g.fillGradient(0, h * 6 / 10, w, h, 0xFF0C1A33, 0xFF17345A);
            int dot = Math.max(1, Math.round(h / 540f));
            for (float[] s : STARS) {
                double glow = 0.35 + 0.45 * s[2] + 0.2 * Math.sin(time * (0.6 + s[2] * 1.8) + s[0] * 40);
                int size = s[2] > 0.85 ? dot * 2 : dot;
                p.rect(s[0] * w, s[1] * h, size, size, Pen.alpha(0xFFE6F0FF, glow));
            }
            int accent = Look.accent();
            ribbon(g, w, h, time, 0.30, 0.34, 0, Pen.alpha(0xFF8B5CF6, 0.34));
            ribbon(g, w, h, time, 0.38, 0.30, 2.1, Pen.alpha(0xFF2DC7D3, 0.36));
            ribbon(g, w, h, time, 0.46, 0.34, 4.4, Pen.alpha(accent, 0.46));
            int lh = Math.round(w * 864f / 3840);
            g.blit(GuiPipeline.TEXTURED, LAND, 0, h - lh, 0f, 0f, w, lh, 3840, 864, 3840, 864, 0xFFFFFFFF);
        }
    }

    /** Wstęga zorzy: ostra dolna krawędź i światło gasnące ku górze. */
    private static void ribbon(GuiGraphicsExtractor g, int w, int h, double time, double at, double tall, double shift, int color) {
        int step = Math.max(1, w / 640);
        for (int x = 0; x < w; x += step) {
            double f = x / (double) w;
            double y = at + 0.055 * Math.sin(f * 5.2 + time * 0.11 + shift) + 0.025 * Math.sin(f * 13 - time * 0.17 + shift * 2);
            double light = 0.5 + 0.32 * Math.sin(f * 7.5 + time * 0.23 + shift) + 0.18 * Math.sin(f * 31 + time * 0.5 + shift * 3);
            int c = Pen.alpha(color, light), none = color & 0xFFFFFF;
            int base = (int) (y * h), up = (int) (tall * h * (0.7 + 0.3 * Math.sin(f * 19 + time * 0.31 + shift)));
            g.fillGradient(x, base - up, Math.min(w, x + step), base, none, c);
            g.fillGradient(x, base, Math.min(w, x + step), base + h / 22, c, none);
        }
    }

    public static void draw(GuiGraphicsExtractor g, List<? extends GuiEventListener> children) {
        background(g);
        Minecraft mc = Minecraft.getInstance();
        List<AbstractWidget> main = new ArrayList<>(), half = new ArrayList<>(), icons = new ArrayList<>(), links = new ArrayList<>();
        for (GuiEventListener c : children)
            if (c instanceof AbstractWidget w && w.isVisible())
                (switch (kind(w)) { case MAIN -> main; case HALF -> half; case ICON -> icons; case LINK -> links; }).add(w);

        try (Pen p = new Pen(g)) {
            float u = Math.min(p.width / 760f, p.height / 430f);
            p.u = u;
            g.nextStratum();
            // ciemniejszy lewy brzeg, żeby napisy były czytelne na tle zorzy
            int shade = Math.round(408 * u);
            for (int i = 0; i < 128; i++) g.fill(shade * i / 128, 0, shade * (i + 1) / 128, p.height, Pen.alpha(0xFF050814, 0.6 * (1 - i / 128.0)));

            float x = 48 * u, wide = 236 * u, tall = 34 * u, gap = 8 * u;
            int rows = main.size() + (half.isEmpty() ? 0 : 1);
            float y = Math.max(18 * u, (p.height - (88 * u + rows * (tall + gap) + 44 * u)) / 2);
            String name = "ZORZA";
            float lx = x - 2 * u;
            for (int i = 0; i < name.length(); i++) {
                String s = name.substring(i, i + 1);
                p.text(s, lx, y + 26 * u, 52, true, Pen.mix(0xFFFFFFFF, Look.accent(), 0.15 + i * 0.16));
                lx += p.width(s, 52, true) + 3 * u;
            }
            p.text("Minecraft " + SharedConstants.getCurrentVersion().name(), x, y + 62 * u, 12, false, 0xFFB9C4E6);
            y += 88 * u;

            for (int i = 0; i < main.size(); i++, y += tall + gap) button(g, p, main.get(i), x, y, wide, tall, i == 0);
            for (int i = 0; i < half.size(); i++) button(g, p, half.get(i), x + i * (wide + gap) / half.size(), y, (wide - gap * (half.size() - 1)) / half.size(), tall, false);
            if (!half.isEmpty()) y += tall + gap;
            for (int i = 0; i < icons.size(); i++) button(g, p, icons.get(i), x + i * 36 * u, y + 4 * u, 28 * u, 28 * u, false);

            float by = p.height - 16 * u;
            for (AbstractWidget w : links) {
                String s = w.getMessage().getString();
                float tw = p.width(s, 9, false);
                place(g, p, w, p.width - tw - 16 * u, by - 7 * u, tw, 14 * u);
                p.text(s, p.width - tw - 16 * u, by, 9, false, w.isHighlighted() ? Look.TEXT : 0xFFA3AED0);
            }
            player(g, p, mc, u);
        }
    }

    private static void player(GuiGraphicsExtractor g, Pen p, Minecraft mc, float u) {
        if (skin == null) skin = mc.getSkinManager().createLookup(mc.getGameProfile(), false);
        String name = mc.getUser().getName();
        float w = p.width(name, 11, true) + 46 * u, x = p.width - w - 16 * u, y = 16 * u;
        p.round(x, y, w, 32 * u, 10 * u, 0x8C0A0E1A);
        PlayerFaceExtractor.extractRenderState(g, skin.get(), Math.round(x + 6 * u), Math.round(y + 6 * u), Math.round(20 * u));
        p.text(name, x + 34 * u, y + 16 * u, 11, true, Look.TEXT);
    }

    /** Ustawia prawdziwy przycisk i odświeża jego stan (najechanie, dymek, kursor), rysując go niewidocznie. */
    private static void place(GuiGraphicsExtractor g, Pen p, AbstractWidget w, float x, float y, float width, float height) {
        int l = Math.round(x / p.gui), t = Math.round(y / p.gui);
        w.setRectangle(Math.max(1, Math.round((x + width) / p.gui) - l), Math.max(1, Math.round((y + height) / p.gui) - t), l, t);
        w.setAlpha(0);
        g.pose().pushMatrix();
        g.pose().scale(p.gui);
        w.extractRenderState(g);
        g.pose().popMatrix();
    }

    private static void button(GuiGraphicsExtractor g, Pen p, AbstractWidget w, float x, float y, float width, float height, boolean first) {
        place(g, p, w, x, y, width, height);
        float u = p.u, mid = y + height / 2, r = 10 * u;
        boolean over = w.isActive() && w.isHighlighted();
        if (over) p.round(x - u, y - u, width + 2 * u, height + 2 * u, r + u, Pen.alpha(Look.accent(), 0.85));
        if (first && w.isActive()) {
            p.round(x, y, width, height, r, over ? Pen.mix(Look.accent(), 0xFFFFFFFF, 0.25) : Look.accent(), Pen.mix(Look.accent(), 0xFF8B5CF6, 0.7));
        } else {
            p.round(x, y, width, height, r, over ? 0xFF1B2442 : 0xC20D1324);
        }
        int color = !w.isActive() ? 0xFF66708F : first ? Look.DARK : Look.TEXT;
        String icon = icon(key(w), w.getMessage().getString());
        if (kind(w) == Kind.ICON) {
            if (icon != null) p.icon(icon, x + (width - 16 * u) / 2, mid - 8 * u, 16 * u, color);
            else p.center(w.getMessage().getString().substring(0, Math.min(1, w.getMessage().getString().length())), x + width / 2, mid, 11, true, color);
            return;
        }
        boolean half = kind(w) == Kind.HALF;
        float tx = x + (half ? 11 : 14) * u;
        if (icon != null) {
            p.icon(icon, tx, mid - 8 * u, 16 * u, color);
            tx += (half ? 21 : 25) * u;
        }
        p.text(p.cut(w.getMessage().getString().replaceAll("(\\.\\.\\.|…)$", ""), 12, true, x + width - 6 * u - tx), tx, mid, 12, true, color);
    }

    private static String icon(String key, String text) {
        if (text.equals("Zorza")) return "gear";
        return switch (key) {
            case "menu.singleplayer" -> "user";
            case "menu.multiplayer" -> "users";
            case "menu.online" -> "globe";
            case "menu.options" -> "gear";
            case "options.language" -> "globe";
            case "options.accessibility" -> "access";
            default -> key.contains("friend") ? "users" : key.startsWith("modmenu") || text.startsWith("Mod") ? "keys" : null;
        };
    }
}
