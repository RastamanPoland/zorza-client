package pl.zorza.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * Rysuje w prawdziwych pikselach ekranu, a nie w dużych „pikselach” interfejsu gry. Litery, ikony i rogi
 * zawsze trafiają dokładnie w piksele (1:1), więc nic się nie rozmywa. „u” to liczba pikseli na jednostkę rysunku.
 */
final class Pen implements AutoCloseable {
    private static final int[] SIZES = {9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 32, 34, 36, 40, 44, 48, 56, 64, 80, 96, 128, 160};
    private static final Style[][] FONTS = new Style[2][SIZES.length];
    /** Gotowe litery i ich szerokości; najwyżej jeden wpis na literę i rozmiar, więc pamięć nie rośnie. */
    private static final int LETTERS = 0x180 + 0x20;
    private static final FormattedCharSequence[][][] GLYPHS = new FormattedCharSequence[2][SIZES.length][];
    private static final float[][][] WIDTHS = new float[2][SIZES.length][];
    private static final Identifier DISC = Identifier.fromNamespaceAndPath("zorza", "textures/disc.png");
    private static final Identifier COMPASS = Identifier.fromNamespaceAndPath("zorza", "textures/compass.png");
    private static final Identifier[] ICONS = new Identifier[Icons.SIZES.length];
    static {
        for (int b = 0; b < 2; b++)
            for (int i = 0; i < SIZES.length; i++)
                FONTS[b][i] = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("zorza", (b == 1 ? "b" : "r") + SIZES[i])));
        for (int i = 0; i < ICONS.length; i++) ICONS[i] = Identifier.fromNamespaceAndPath("zorza", "textures/icons_" + Icons.SIZES[i] + ".png");
    }

    final GuiGraphicsExtractor g;
    final int width, height;
    final float gui;
    float u;
    boolean smooth = true;
    private final Font font = Minecraft.getInstance().font;

    Pen(GuiGraphicsExtractor g) {
        this.g = g;
        gui = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        u = gui;
        width = Math.round(g.guiWidth() * gui);
        height = Math.round(g.guiHeight() * gui);
        g.pose().pushMatrix();
        g.pose().scale(1 / gui);
    }

    @Override
    public void close() { g.pose().popMatrix(); }

    static int alpha(int color, double a) {
        return (int) Math.round((color >>> 24) * Math.clamp(a, 0, 1)) << 24 | color & 0xFFFFFF;
    }

    static int mix(int a, int b, double f) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) r |= (int) Math.round((a >>> s & 255) + ((b >>> s & 255) - (a >>> s & 255)) * f) << s;
        return r;
    }

    /** Ciemny albo jasny napis, zależnie od tego, co widać na danym kolorze. */
    static int on(int color) { return (color >> 16 & 255) * 0.3 + (color >> 8 & 255) * 0.59 + (color & 255) * 0.11 > 130 ? Look.DARK : Look.TEXT; }

    void rect(float x, float y, float w, float h, int color) {
        if (color >>> 24 != 0) g.fill(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h), color);
    }

    void round(float x, float y, float w, float h, float r, int color) { round(x, y, w, h, r, color, color); }

    /** Zaokrąglony prostokąt z przejściem kolorów od lewej do prawej; rogi pochodzą z gotowych, gładkich kół. */
    void round(float fx, float fy, float fw, float fh, float fr, int left, int right) {
        int x = Math.round(fx), y = Math.round(fy), x2 = Math.round(fx + fw), y2 = Math.round(fy + fh);
        if (left >>> 24 == 0 && right >>> 24 == 0 || x2 <= x || y2 <= y) return;
        int r = Math.min(Math.min(Math.round(fr), 48), Math.min(x2 - x, y2 - y) / 2);
        if (r > 0) {
            int u = (r - 1) % 8 * 96, v = (r - 1) / 8 * 96;
            corner(x, y, u, v, r, left);
            corner(x, y2 - r, u, v + r, r, left);
            corner(x2 - r, y, u + r, v, r, right);
            corner(x2 - r, y2 - r, u + r, v + r, r, right);
            across(x + r, y, x2 - r, y + r, x + r, x2 - r, left, right);
            across(x + r, y2 - r, x2 - r, y2, x + r, x2 - r, left, right);
        }
        across(x, y + r, x2, y2 - r, x + r, x2 - r, left, right);
    }

    private void corner(int x, int y, int u, int v, int r, int color) { g.blit(GuiPipeline.TEXTURED, DISC, x, y, u, v, r, r, 768, 576, color); }

    private void across(int x, int y, int x2, int y2, int from, int to, int left, int right) {
        if (x2 <= x || y2 <= y) return;
        if (left == right) {
            g.fill(x, y, x2, y2, left);
            return;
        }
        int steps = Math.min(96, x2 - x);
        for (int i = 0; i < steps; i++) {
            int a = x + (x2 - x) * i / steps, b = x + (x2 - x) * (i + 1) / steps;
            g.fill(a, y, b, y2, mix(left, right, Math.clamp(((a + b) / 2.0 - from) / Math.max(1, to - from), 0, 1)));
        }
    }

    /** Gładkie koło dowolnej wielkości (obrazek ma 2 punkty zapasu na brzegu). */
    void disc(float x, float y, float r, int color) {
        int s = Math.round(r * 2 * 128 / 124);
        g.blit(GuiPipeline.TEXTURED, COMPASS, Math.round(x - s / 2f), Math.round(y - s / 2f), 0, 0, s, s, 128, 128, 256, 128, color);
    }

    /** Strzałka obrócona o podany kąt; 0 wskazuje w górę. */
    void arrow(float x, float y, float size, double degrees, int color) {
        int s = Math.max(4, Math.round(size));
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().rotate((float) Math.toRadians(degrees));
        g.pose().translate(-s / 2f, -s / 2f);
        g.blit(GuiPipeline.TEXTURED, COMPASS, 0, 0, 128, 0, s, s, 128, 128, 256, 128, color);
        g.pose().popMatrix();
    }

    /** Kolor tęczy przesuwający się z czasem; „at” to miejsce na tęczy (1 = cały obrót). */
    static int rainbow(float at, float strength) { return 0xFF000000 | java.awt.Color.HSBtoRGB(at - System.nanoTime() / 1_000_000 % 6000 / 6000f, strength, 1); }

    /** Zaokrąglone tło, którego kolor zależy od odległości od lewej krawędzi. */
    void sweep(float fx, float fy, float fw, float fh, float fr, java.util.function.IntUnaryOperator color) {
        int x = Math.round(fx), y = Math.round(fy), x2 = Math.round(fx + fw), y2 = Math.round(fy + fh);
        int r = Math.min(Math.min(Math.round(fr), 48), Math.min(x2 - x, y2 - y) / 2);
        if (r > 0) {
            int u = (r - 1) % 8 * 96, v = (r - 1) / 8 * 96, left = color.applyAsInt(r / 2), right = color.applyAsInt(x2 - x - r / 2);
            corner(x, y, u, v, r, left);
            corner(x, y2 - r, u, v + r, r, left);
            corner(x2 - r, y, u + r, v, r, right);
            corner(x2 - r, y2 - r, u + r, v + r, r, right);
            g.fill(x, y + r, x + r, y2 - r, left);
            g.fill(x2 - r, y + r, x2, y2 - r, right);
        }
        int step = Math.max(2, Math.round(gui * 1.5f));
        for (int i = x + r; i < x2 - r; i += step) g.fill(i, y, Math.min(i + step, x2 - r), y2, color.applyAsInt(i - x));
    }

    /** Sama ramka po wewnętrznej stronie; kolor zależy od odległości od lewej i górnej krawędzi. */
    void ring(float fx, float fy, float fw, float fh, float fr, int t, java.util.function.IntUnaryOperator color) {
        int x = Math.round(fx), y = Math.round(fy), w = Math.round(fx + fw) - x, h = Math.round(fy + fh) - y;
        int r = Math.min(Math.min(Math.round(fr), 48), Math.min(w, h) / 2), step = Math.max(2, Math.round(gui * 2));
        if (w <= 2 * t || h <= 2 * t) return;
        for (int i = r; i < w - r; i += step) {
            int n = Math.min(step, w - r - i);
            g.fill(x + i, y, x + i + n, y + t, color.applyAsInt(i));
            g.fill(x + i, y + h - t, x + i + n, y + h, color.applyAsInt(i + h));
        }
        int from = Math.max(r, r == 0 ? t : 0);
        for (int i = from; i < h - from; i += step) {
            int n = Math.min(step, h - from - i);
            g.fill(x, y + i, x + t, y + i + n, color.applyAsInt(i));
            g.fill(x + w - t, y + i, x + w, y + i + n, color.applyAsInt(i + w));
        }
        for (int i = 0; i < r; i++) { // rogi: po jednym pasku w każdym rzędzie, z łagodnym brzegiem
            double d = r - i - 0.5, out = r - Math.sqrt(r * (double) r - d * d), in = d >= r - t ? r : r - Math.sqrt((r - t) * (double) (r - t) - d * d);
            int a = (int) Math.ceil(out), b = Math.max(a, (int) Math.floor(in));
            for (int k = 0; k < 4; k++) {
                int row = k < 2 ? y + i : y + h - 1 - i, c = color.applyAsInt((k % 2 == 0 ? a : w - a) + (k < 2 ? i : h - i));
                span(x, w, k % 2 == 1, a, b, row, c);
                if (a > out) span(x, w, k % 2 == 1, a - 1, a, row, alpha(c, a - out));
                if (in > b && b < r) span(x, w, k % 2 == 1, b, b + 1, row, alpha(c, in - b));
            }
        }
    }

    private void span(int x, int w, boolean right, int a, int b, int y, int color) {
        if (b > a) g.fill(right ? x + w - b : x + a, y, right ? x + w - a : x + b, y + 1, color);
    }

    /** Przedmiot jak w ekwipunku; „scale” 1 to 16 pikseli. */
    void item(net.minecraft.world.item.ItemStack item, float x, float y, float scale) {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale);
        g.item(item, 0, 0);
        g.pose().popMatrix();
    }

    void frame(float x, float y, float w, float h, int color) {
        int t = Math.max(1, Math.round(gui / 2));
        rect(x - t, y - t, w + 2 * t, t, color);
        rect(x - t, y + h, w + 2 * t, t, color);
        rect(x - t, y, t, h, color);
        rect(x + w, y, t, h, color);
    }

    /** Ikona w najbliższej gotowej wielkości, wyśrodkowana w podanym kwadracie. */
    void icon(String name, float x, float y, float size, int color) {
        int at = Icons.NAMES.indexOf(name), best = 0;
        if (at < 0) return;
        for (int i = 1; i < Icons.SIZES.length; i++) if (Math.abs(Icons.SIZES[i] - size) < Math.abs(Icons.SIZES[best] - size)) best = i;
        int s = Icons.SIZES[best], rows = (Icons.NAMES.size() + 7) / 8;
        g.blit(GuiPipeline.TEXTURED, ICONS[best], Math.round(x + (size - s) / 2), Math.round(y + (size - s) / 2), at % 8 * s, at / 8 * s, s, s, s * 8, s * rows, color);
    }

    // Gładka czcionka zna alfabet łaciński; inne pisma rysuje czcionka gry.
    private static int letter(char c) {
        if (c < 0x180) return c;
        if (c >= 0x2013 && c <= 0x2026) return 0x180 + c - 0x2013;
        return c == 0x2190 ? 0x180 + 20 : c == 0x2192 ? 0x180 + 21 : -1;
    }

    private boolean smooth(String s) {
        if (!smooth) return false;
        for (int i = 0; i < s.length(); i++) if (letter(s.charAt(i)) < 0) return false;
        return true;
    }

    private int index(float size) {
        float px = size * u;
        int best = 0;
        for (int i = 1; i < SIZES.length; i++) if (Math.abs(SIZES[i] - px) < Math.abs(SIZES[best] - px)) best = i;
        return best;
    }

    private float advance(char c, int bold, int size) {
        if (GLYPHS[bold][size] == null) {
            GLYPHS[bold][size] = new FormattedCharSequence[LETTERS];
            WIDTHS[bold][size] = new float[LETTERS];
        }
        int i = letter(c);
        if (GLYPHS[bold][size][i] == null) {
            GLYPHS[bold][size][i] = FormattedCharSequence.codepoint(c, FONTS[bold][size]);
            WIDTHS[bold][size][i] = font.getSplitter().stringWidth(GLYPHS[bold][size][i]);
        }
        return WIDTHS[bold][size][i];
    }

    float width(String s, float size, boolean bold) {
        if (!smooth(s)) return font.width(s) * size * u / 10;
        float w = 0;
        int i = index(size);
        for (int c = 0; c < s.length(); c++) w += advance(s.charAt(c), bold ? 1 : 0, i);
        return w;
    }

    /** Tekst od lewej; „middle” to środek wysokości wielkich liter. */
    void text(String s, float x, float middle, float size, boolean bold, int color) {
        if (color >>> 24 == 0) return;
        if (!smooth(s)) {
            float k = size * u / 10;
            g.pose().pushMatrix();
            g.pose().translate(Math.round(x), Math.round(middle - 3.5f * k));
            g.pose().scale(k);
            g.text(font, s, 0, 0, color, true);
            g.pose().popMatrix();
            return;
        }
        int i = index(size), b = bold ? 1 : 0;
        // gra stawia dolną krawędź liter 7 jednostek pod podanym miejscem, bez względu na rozmiar czcionki
        int y = Math.round(middle + SIZES[i] * 0.364f) - 7;
        float at = x;
        for (int c = 0; c < s.length(); c++) {
            char ch = s.charAt(c);
            float w = advance(ch, b, i);
            if (ch != ' ') g.text(font, GLYPHS[b][i][letter(ch)], Math.round(at), y, color, false);
            at += w;
        }
    }

    void center(String s, float x, float middle, float size, boolean bold, int color) { text(s, x - width(s, size, bold) / 2, middle, size, bold, color); }

    String cut(String s, float size, boolean bold, float max) {
        if (width(s, size, bold) <= max) return s;
        while (s.length() > 1 && width(s + "…", size, bold) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    /** Dzieli tekst na linie; ostatnia dozwolona linia kończy się wielokropkiem, jeśli coś się nie zmieściło. */
    List<String> wrap(String s, float size, float max, int lines) {
        List<String> out = new ArrayList<>();
        String line = "";
        String[] words = s.split(" ");
        for (int i = 0; i < words.length; i++) {
            String next = line.isEmpty() ? words[i] : line + " " + words[i];
            if (line.isEmpty() || width(next, size, false) <= max) {
                line = next;
                continue;
            }
            if (out.size() == lines - 1) {
                out.add(cut(line + " " + String.join(" ", java.util.Arrays.asList(words).subList(i, words.length)), size, false, max));
                return out;
            }
            out.add(line);
            line = words[i];
        }
        out.add(cut(line, size, false, max));
        return out;
    }
}
