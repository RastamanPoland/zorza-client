package pl.zorza.mod;

import java.util.List;

/** Wygląd wspólny dla menu i wszystkich dodatków. */
public final class Look {
    /** Gotowe kolory w okienku wyboru. */
    static final int[] COLORS = {0xFFF4F6FF, 0xFF3DDC97, 0xFF38BDF8, 0xFF9B7BFF, 0xFFF472B6, 0xFFFB7185, 0xFFFB923C, 0xFFFACC15, 0xFF0A0D18, 0xFF64748B};
    static final int TEXT = 0xFFF4F6FF, MUTED = 0xFF9AA3C7, DARK = 0xFF0A0D18, DANGER = 0xFFFB7185;

    static final Opt MENU = Opt.choice("menu", "Menu style", "Styl menu", "Windows: movable lists like in old clients", "Okienka: przesuwane listy jak w dawnych klientach", 0, "Zorza", "Zorza", "Windows", "Okienka");
    static final Opt CLEAR = Opt.slider("clear", "Menu transparency", "Przezroczystość menu", "How much of the game shows through this menu", "Jak mocno widać grę przez to menu", 0, 90, 5, 15, "%");
    static final Opt ACCENT = Opt.color("accent", "Main color", "Kolor główny", "Color of buttons, switches and highlights", "Kolor przycisków, przełączników i wyróżnień", COLORS[1]);
    static final Opt SMOOTH = Opt.toggle("smooth", "Smooth font in the game", "Gładka czcionka w grze", "Off: add-ons use the Minecraft font", "Po wyłączeniu dodatki używają czcionki Minecrafta", true);
    public static final Opt TITLE = Opt.toggle("title", "Zorza main menu", "Menu główne Zorzy", "Off: the normal Minecraft main menu", "Po wyłączeniu wraca zwykłe menu główne Minecrafta", true);
    static final Opt NOTES = Opt.toggle("notes", "Messages about shortcuts", "Napis po użyciu skrótu", "Shows for a moment what a key turned on or off", "Przez chwilę pokazuje, co klawisz włączył lub wyłączył", true);
    static final Opt SNAP = Opt.toggle("magnet", "Snapping", "Przyciąganie", "While arranging, add-ons stick to edges, the center and each other", "Przy układaniu dodatki przyklejają się do krawędzi, środka i do siebie", true);
    static final List<Opt> ALL = List.of(MENU, CLEAR, ACCENT, SMOOTH, TITLE, NOTES, SNAP);

    static int accent() { return ACCENT.v; }
}
