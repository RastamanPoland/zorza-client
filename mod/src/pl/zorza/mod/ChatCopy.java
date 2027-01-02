package pl.zorza.mod;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Kopiowanie wiadomości jednym kliknięciem przy otwartym czacie. */
public final class ChatCopy {
    /** Cała wiadomość (może mieć kilka wierszy) i jej miejsce w jednostkach gry. */
    public record Spot(Component message, float x, float y, float w, float h) {}
    /** Dodawane do okna czatu gry przez ChatMixin. */
    public interface Chat { Spot zorza$at(double x, double y); }

    /** Dokąd trafia tekst. Test podmienia to, żeby nie ruszać schowka. */
    public static Consumer<String> out = s -> Minecraft.getInstance().keyboardHandler.setClipboard(s);
    private static String last = "";
    private static long copied;

    private static Spot at(double x, double y) { return ((Chat) Minecraft.getInstance().gui.hud.getChat()).zorza$at(x, y); }

    public static boolean click(MouseButtonEvent e) {
        int button = Addon.CHATCOPY.opt("button").v;
        if (!Addon.CHATCOPY.on || !(e.isLeftMouse() && button != 1 || e.isRightMouse() && button != 2)) return false;
        Spot s = at(e.x(), e.y());
        if (s == null) return false;
        String text = s.message.getString().replaceAll("§.", "");
        if (Addon.CHATTIME.on) text = text.replaceFirst("^\\d\\d:\\d\\d ", ""); // godzinę dopisał nasz dodatek, nie nadawca
        boolean more = Minecraft.getInstance().hasControlDown() && !last.isEmpty();
        last = more ? last + "\n" + text : text;
        out.accept(last);
        copied = System.nanoTime();
        return true;
    }

    public static void paint(GuiGraphicsExtractor g) {
        if (!Addon.CHATCOPY.on) return;
        Minecraft mc = Minecraft.getInstance();
        double mx = mc.mouseHandler.getScaledXPos(mc.getWindow()), my = mc.mouseHandler.getScaledYPos(mc.getWindow());
        Spot s = at(mx, my);
        if (s == null) return;
        boolean done = System.nanoTime() - copied < 1_200_000_000L;
        try (Pen p = new Pen(g)) {
            p.u = p.gui;
            float x = s.x * p.gui, y = s.y * p.gui, w = s.w * p.gui, h = s.h * p.gui;
            p.rect(x, y, w, h, Pen.alpha(Look.accent(), done ? 0.3 : 0.14));
            p.rect(x, y, 2 * p.gui, h, Look.accent());
            String label = done ? Zorza.t("Copied", "Skopiowano") : Zorza.t("Click to copy", "Kliknij, żeby skopiować");
            float tw = p.width(label, 8, true) + 12 * p.u, th = 14 * p.u;
            float tx = Math.min(x + w + 4 * p.u, p.width - tw - 2 * p.u), ty = Math.min(y + h / 2 - th / 2, p.height - th);
            p.round(tx, ty, tw, th, 5 * p.u, done ? Look.accent() : 0xF00B0F1D);
            p.text(label, tx + 6 * p.u, ty + th / 2, 8, true, done ? Pen.on(Look.accent()) : Look.TEXT);
        }
        g.requestCursor(CursorTypes.POINTING_HAND);
    }
}
