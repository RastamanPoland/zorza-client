package pl.zorza.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * Rysuje w prawdziwych pikselach ekranu, a nie w dużych „pikselach” interfejsu gry,
 * dzięki czemu krawędzie i litery są gładkie. „u” to liczba pikseli na jednostkę rysunku.
 */
final class Pen implements AutoCloseable {
    private static final int[] SIZES = {9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 32, 34, 36, 40, 44, 48, 56, 64, 80, 96, 128, 160};
    private static final Style[][] FONTS = new Style[2][SIZES.length];
    static {
        for (int b = 0; b < 2; b++)
            for (int i = 0; i < SIZES.length; i++)
                FONTS[b][i] = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("zorza", (b == 1 ? "b" : "r") + SIZES[i])));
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

    void rect(float x, float y, float w, float h, int color) {
        if (color >>> 24 != 0) g.fill(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h), color);
    }

    void round(float x, float y, float w, float h, float r, int color) { round(x, y, w, h, r, color, color); }

    /** Zaokrąglony prostokąt z wygładzonymi rogami i przejściem kolorów od lewej do prawej. */
    void round(float fx, float fy, float fw, float fh, float fr, int left, int right) {
        int x = Math.round(fx), y = Math.round(fy), x2 = Math.round(fx + fw), y2 = Math.round(fy + fh);
        int r = Math.min(Math.round(fr), Math.min(x2 - x, y2 - y) / 2);
        if (left >>> 24 == 0 && right >>> 24 == 0 || x2 <= x || y2 <= y) return;
        for (int i = 0; i < r; i++) {
            double in = r - Math.sqrt(r * (double) r - (r - i - 0.5) * (r - i - 0.5));
            int full = (int) Math.ceil(in);
            double edge = full - in;
            for (int row : new int[]{y + i, y2 - 1 - i}) {
                across(x + full, row, x2 - full, row + 1, x, x2, left, right);
                if (full > 0 && edge > 0.03) {
                    g.fill(x + full - 1, row, x + full, row + 1, alpha(left, edge));
                    g.fill(x2 - full, row, x2 - full + 1, row + 1, alpha(right, edge));
                }
            }
        }
        across(x, y + r, x2, y2 - r, x, x2, left, right);
    }

    private void across(int x, int y, int x2, int y2, int from, int to, int left, int right) {
        if (x2 <= x || y2 <= y) return;
        if (left == right) {
            g.fill(x, y, x2, y2, left);
            return;
        }
        int steps = Math.min(24, x2 - x);
        for (int i = 0; i < steps; i++) {
            int a = x + (x2 - x) * i / steps, b = x + (x2 - x) * (i + 1) / steps;
            g.fill(a, y, b, y2, mix(left, right, ((a + b) / 2.0 - from) / (to - from)));
        }
    }

    /** Ramka: większy kształt pod spodem, więc wnętrze trzeba potem zamalować. */
    void frame(float x, float y, float w, float h, int color) {
        int t = Math.max(1, Math.round(gui / 2));
        rect(x - t, y - t, w + 2 * t, t, color);
        rect(x - t, y + h, w + 2 * t, t, color);
        rect(x - t, y, t, h, color);
        rect(x + w, y, t, h, color);
    }

    void icon(String name, float x, float y, float size, int color) {
        int s = Math.round(size);
        g.blit(GuiPipeline.TEXTURED, Identifier.fromNamespaceAndPath("zorza", "textures/icon/" + name + ".png"), Math.round(x), Math.round(y), 0f, 0f, s, s, 48, 48, 48, 48, color);
    }

    // Gładka czcionka zna alfabet łaciński; inne pisma rysuje czcionka gry.
    private boolean smooth(String s) { return smooth && s.chars().allMatch(c -> c < 0x180 || c >= 0x2013 && c <= 0x2026 || c == 0x2190 || c == 0x2192); }

    private int index(float size) {
        float px = size * u;
        int best = 0;
        for (int i = 1; i < SIZES.length; i++) if (Math.abs(SIZES[i] - px) < Math.abs(SIZES[best] - px)) best = i;
        return best;
    }

    float width(String s, float size, boolean bold) {
        if (!smooth(s)) return font.width(s) * size * u / 10;
        return font.width(Component.literal(s).withStyle(FONTS[bold ? 1 : 0][index(size)]));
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
        int i = index(size);
        // gra stawia dolną krawędź liter 7 jednostek pod podanym miejscem, bez względu na rozmiar czcionki
        int base = Math.round(middle + SIZES[i] * 0.364f);
        g.text(font, Component.literal(s).withStyle(FONTS[bold ? 1 : 0][i]), Math.round(x), base - 7, color, false);
    }

    void center(String s, float x, float middle, float size, boolean bold, int color) { text(s, x - width(s, size, bold) / 2, middle, size, bold, color); }

    String cut(String s, float size, float max) {
        if (width(s, size, false) <= max) return s;
        while (s.length() > 1 && width(s + "…", size, false) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }
}
