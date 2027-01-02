package pl.zorza.mod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static pl.zorza.mod.Zorza.t;

/** Jeden dodatek z menu. Położenie to ułamek wolnego miejsca (0–1), więc pasuje do każdego okna. */
public abstract class Addon {
    private static final long START = System.nanoTime();
    private static final Clicks LEFT = new Clicks(), RIGHT = new Clicks();
    /** Przy ustawianiu puste dodatki (np. bez zbroi) pokazują przykład, żeby dało się je złapać. */
    static boolean sample;

    public static final Addon FPS = new Line("fps", "FPS", "FPS", "Frames per second", "Liczba klatek na sekundę", true, 0.008, 0.012,
        () -> "" + mc().getFps(), () -> "FPS");
    public static final Addon PING = new Line("ping", "Ping", "Ping", "Delay to the server", "Opóźnienie do serwera", false, 0.008, 0.17,
        () -> {
            var info = mc().player == null ? null : mc().player.connection.getPlayerInfo(mc().player.getUUID());
            return "" + (info == null ? 0 : info.getLatency());
        }, () -> "ms");
    public static final Addon CPS = new Line("cps", "Click speed", "Kliknięcia", "Clicks per second, left and right button", "Kliknięcia na sekundę, lewy i prawy przycisk", false, 0.008, 0.25,
        () -> LEFT.count() + " | " + RIGHT.count(), () -> "CPS");
    public static final Addon COORDS = new Line("coords", "Coordinates", "Współrzędne", "Your position and direction", "Twoje położenie i kierunek", true, 0.008, 0.09,
        () -> {
            var p = mc().player;
            return p == null ? "0 0 0" : p.getBlockX() + "  " + p.getBlockY() + "  " + p.getBlockZ();
        }, Addon::side);
    public static final Addon BIOME = new Line("biome", "Biome", "Biom", "The biome you are in", "Nazwa biomu, w którym jesteś", false, 0.008, 0.33,
        () -> {
            var p = mc().player;
            if (p == null || mc().level == null) return "—";
            return mc().level.getBiome(p.blockPosition()).unwrapKey()
                .map(k -> Component.translatable(k.identifier().toLanguageKey("biome")).getString()).orElse("—");
        }, () -> "");
    public static final Addon KEYS = new Keys();
    public static final Addon ARMOR = new Armor();
    public static final Addon EFFECTS = new Effects();
    public static final Addon CLOCK = new Line("clock", "Clock", "Zegar", "The real time", "Prawdziwa godzina", false, 0.992, 0.98,
        () -> LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")), () -> "");
    public static final Addon SESSION = new Line("session", "Play time", "Czas gry", "Time since the game started", "Czas od włączenia gry", false, 0.992, 0.90,
        () -> {
            long s = (System.nanoTime() - START) / 1_000_000_000L;
            return s >= 3600 ? "%d:%02d:%02d".formatted(s / 3600, s / 60 % 60, s % 60) : "%d:%02d".formatted(s / 60, s % 60);
        }, () -> "");
    public static final Addon COMPASS = new Compass();
    public static final Addon SPEED = new Line("speed", "Speed", "Prędkość", "How fast you are moving", "Jak szybko się poruszasz", false, 0.2, 0.17,
        () -> {
            var p = mc().player;
            return p == null ? "0.0" : "%.1f".formatted(Math.hypot(p.getX() - p.xo, p.getZ() - p.zo) * 20);
        }, () -> t("blocks/s", "bl./s"));
    public static final Addon DAY = new Line("day", "World day", "Dzień świata", "Day number and time in the world", "Numer dnia i godzina w świecie", false, 0.16, 0.012,
        () -> {
            if (mc().level == null) return "12:00";
            long time = Daytime.real(), hour = (time + 6000) % 24000;
            return "%02d:%02d".formatted(hour / 1000, hour % 1000 * 60 / 1000);
        }, () -> t("day ", "dzień ") + (mc().level == null ? 1 : Daytime.real() / 24000 + 1));
    public static final Addon COUNT = new Line("count", "Item count", "Liczba sztuk", "How many of the held item you carry", "Ile masz przy sobie tego, co trzymasz", false, 0.2, 0.25,
        () -> {
            var p = mc().player;
            if (p == null || p.getMainHandItem().isEmpty()) return "";
            int n = 0;
            for (int i = 0; i < p.getInventory().getContainerSize(); i++)
                if (p.getInventory().getItem(i).is(p.getMainHandItem().getItem())) n += p.getInventory().getItem(i).getCount();
            return "" + n;
        }, () -> mc().player == null || mc().player.getMainHandItem().isEmpty() ? "" : mc().player.getMainHandItem().getHoverName().getString());
    public static final Addon TARGET = new Target();
    public static final Addon LIGHT = new Line("light", "Light level", "Poziom światła", "Light from torches where you stand; monsters appear at 0", "Światło pochodni tam, gdzie stoisz; potwory pojawiają się przy 0", false, 0.992, 0.09,
        () -> mc().player == null || mc().level == null ? "15" : "" + mc().level.getBrightness(LightLayer.BLOCK, mc().player.blockPosition()), () -> t("light", "światło"));
    public static final Addon MEMORY = new Line("memory", "Memory", "Pamięć", "Memory used by the game", "Pamięć zajęta przez grę", false, 0.992, 0.012,
        () -> {
            Runtime r = Runtime.getRuntime();
            return (r.totalMemory() - r.freeMemory()) * 100 / r.maxMemory() + "%";
        }, () -> "RAM");
    public static final Addon SERVER = new Server();
    public static final Addon DEATH = new Line("death", "Last death", "Miejsce śmierci", "Where you last died and how far it is", "Miejsce ostatniej śmierci i odległość do niego", false, 0.5, 0.4,
        () -> mc().player == null ? "" : mc().player.getLastDeathLocation().map(d -> d.pos().getX() + "  " + d.pos().getY() + "  " + d.pos().getZ()).orElse(""),
        () -> mc().player == null ? "" : mc().player.getLastDeathLocation().map(d -> !d.dimension().equals(mc().level.dimension()) ? t("other dimension", "inny wymiar")
            : Math.round(Math.sqrt(d.pos().distSqr(mc().player.blockPosition()))) + " m").orElse(""));
    public static final Addon COMBO = new Line("combo", "Combo", "Ciosy pod rząd", "Hits in a row without being hit yourself", "Twoje trafienia bez otrzymania ciosu", false, 0.17, 0.34,
        () -> "" + Hits.combo, () -> t("combo", "pod rząd"));
    public static final Addon REACH = new Line("reach", "Hit distance", "Zasięg ciosu", "How far away your last hit target was", "Jak daleko był ostatnio trafiony cel", false, 0.17, 0.42,
        () -> "%.2f".formatted(Hits.reach), () -> t("blocks", "bloku"));
    public static final Addon FOOD = new Line("food", "Food", "Najedzenie", "Hunger points and the hidden saturation", "Punkty głodu i ukryty zapas sytości", false, 0.76, 0.98,
        () -> mc().player == null ? "20" : "" + mc().player.getFoodData().getFoodLevel(), () -> mc().player == null ? "+5" : "+%.1f".formatted(mc().player.getFoodData().getSaturationLevel()));
    public static final Addon ARROWS = new Line("arrows", "Arrows", "Strzały", "How many arrows you carry", "Ile strzał masz przy sobie", false, 0.25, 0.98,
        () -> {
            if (mc().player == null) return "64";
            int n = 0;
            var bag = mc().player.getInventory();
            for (int i = 0; i < bag.getContainerSize(); i++) if (bag.getItem(i).is(ItemTags.ARROWS)) n += bag.getItem(i).getCount();
            return "" + n;
        }, () -> t("arrows", "strzał"));

    private static final String[] HOLD = {"Hold the key", "Przytrzymanie", "Press once", "Jedno naciśnięcie"};
    public static final Addon ZOOM = new Hidden("zoom", "Zoom", "Przybliżenie", "Brings distant places closer", "Przybliża odległe miejsca", true,
        Opt.choice("mode", "How it works", "Sposób działania", "Zoom while the key is held, or switch it with one press", "Przybliżenie, gdy trzymasz klawisz, albo włączane jednym naciśnięciem", 0, HOLD),
        Opt.slider("extra", "Strength", "Siła", "How many times closer", "Ile razy bliżej widać", 2, 20, 1, 4, "×"),
        Opt.slider("speed", "Smoothness", "Płynność", "0 switches at once, more means a softer movement", "0 przybliża od razu, więcej daje łagodniejszy ruch", 0, 100, 5, 35, "%"),
        Opt.toggle("wheel", "Mouse wheel", "Kółko myszy", "The wheel changes the strength while zooming", "Podczas przybliżenia kółko zmienia jego siłę", true),
        Opt.toggle("slow", "Slower mouse", "Wolniejsza myszka", "The view turns slower so it is easier to aim", "Widok obraca się wolniej, żeby łatwiej celować", true),
        Opt.toggle("hud", "Hide add-ons", "Ukryj dodatki", "Add-ons disappear while zooming", "Podczas przybliżenia dodatki znikają z ekranu", false));
    public static final Addon FREELOOK = new Hidden("freelook", "Freelook", "Rozglądanie się", "Look around without turning your character", "Rozglądasz się bez obracania postaci", true,
        Opt.choice("mode", "How it works", "Sposób działania", "Look around while the key is held, or switch it with one press", "Gdy trzymasz klawisz, albo włączane jednym naciśnięciem", 0, HOLD),
        Opt.choice("view", "View", "Widok", "Where the camera is", "Skąd patrzy kamera", 0, "From behind", "Zza postaci", "From the eyes", "Z oczu"),
        Opt.toggle("invert", "Invert up and down", "Odwróć górę i dół", "Moving the mouse up looks down", "Ruch myszki w górę patrzy w dół", false));
    public static final Addon WAYPOINTS = new Hidden("waypoint", "Waypoints", "Waypointy", "Shows your marked places in the world", "Pokazuje w świecie zaznaczone miejsca", true,
        Opt.slider("size", "Size", "Rozmiar", "Size of the markers", "Wielkość znaczników", 50, 200, 5, 100, "%"),
        Opt.slider("far", "Show up to", "Pokazuj do", "Farther places are hidden; 0 shows all", "Dalsze miejsca są ukryte; 0 pokazuje wszystkie", 0, 10000, 250, 0, " m"),
        Opt.choice("label", "Name", "Nazwa", "When to show the name of the place", "Kiedy pokazywać nazwę miejsca", 0, "When aimed at", "Po najechaniu", "Always", "Zawsze", "Never", "Nigdy"),
        Opt.toggle("distance", "Distance", "Odległość", "Shows how many blocks away it is", "Pokazuje, ile bloków zostało", true),
        Opt.toggle("death", "Mark place of death", "Zaznacz miejsce śmierci", "Adds a waypoint where you die", "Po śmierci dodaje waypoint w tym miejscu", true));
    public static final Addon SPRINT = new Hidden("sprint", "Auto sprint", "Auto sprint", "Run without holding a key", "Biegasz bez trzymania klawisza", true);
    public static final Addon CROSSHAIR = new Hidden("crosshair", "Crosshair", "Celownik", "Your own shape, size and color", "Własny kształt, rozmiar i kolor", false,
        Opt.choice("extra", "Shape", "Kształt", "Look of the crosshair", "Wygląd celownika", 0, "Cross", "Krzyżyk", "Cross with dot", "Krzyżyk z kropką", "Dot", "Kropka", "Circle", "Kółko", "Letter T", "Litera T"),
        Opt.slider("size", "Size", "Rozmiar", "Size of the whole crosshair", "Wielkość całego celownika", 50, 300, 10, 100, "%"),
        Opt.slider("gap", "Gap", "Przerwa", "Empty space in the middle", "Pusta przestrzeń w środku", 0, 8, 1, 2, ""),
        Opt.toggle("edge", "Dark edge", "Ciemna obwódka", "Easier to see on a bright background", "Lepiej widać na jasnym tle", false),
        Opt.slider("clear", "Transparency", "Przezroczystość", "0 is fully visible", "0 to w pełni widoczny", 0, 90, 5, 0, "%"),
        Opt.color("color", "Color", "Kolor", "Color of the crosshair", "Kolor celownika", Look.COLORS[0]));
    public static final Addon OUTLINE = new Hidden("outline", "Block outline", "Ramka bloku", "Color and thickness of the frame around a block", "Kolor i grubość ramki wokół bloku", false,
        Opt.slider("size", "Thickness", "Grubość", "Thickness of the lines", "Grubość linii", 50, 300, 10, 100, "%"),
        Opt.slider("clear", "Transparency", "Przezroczystość", "0 is fully visible", "0 to w pełni widoczna", 0, 90, 5, 0, "%"),
        Opt.color("color", "Color", "Kolor", "Color of the frame", "Kolor ramki", Look.COLORS[1]));
    public static final Addon HITBOX = new Hidden("hitbox", "Hitboxes", "Hitboxy", "Frames showing where a creature or player can be hit", "Ramki pokazujące, gdzie można trafić stworzenie lub gracza", false,
        Opt.color("color", "Color", "Kolor", "Color of the frames", "Kolor ramek", 0xFFFFFFFF));
    public static final Addon DAMAGE = new Hidden("damage", "Damage numbers", "Liczby obrażeń", "Shows how much damage you dealt, right by the target", "Pokazuje, ile obrażeń zadajesz, tuż przy celu", false,
        Opt.choice("who", "Whose hits", "Czyje ciosy", "Your hits include arrows", "Do Twoich ciosów liczą się też strzały", 0, "Only mine", "Tylko moje", "Everyone's", "Wszystkich"),
        Opt.choice("unit", "Show in", "Podawaj w", "One heart is 2 points", "Jedno serce to 2 punkty", 0, "Points", "Punktach", "Hearts", "Sercach"),
        Opt.toggle("heal", "Healing too", "Także leczenie", "Green numbers when someone gains health", "Zielone liczby, gdy ktoś odzyskuje zdrowie", false),
        Opt.slider("size", "Size", "Wielkość", "Size of the numbers", "Wielkość liczb", 50, 300, 10, 120, "%"),
        Opt.color("color", "Color", "Kolor", "Color of the numbers", "Kolor liczb", 0xFFFB7185));
    public static final Addon HEARTS = new Hidden("hearts", "Hearts over heads", "Serduszka nad głowami", "Health of players and creatures you can see", "Zdrowie graczy i stworzeń, które widzisz", false,
        Opt.choice("who", "Who", "Nad kim", "Over whose heads to show health", "Nad czyimi głowami pokazywać zdrowie", 0, "Everyone", "Wszystkimi", "Players", "Graczami", "Creatures", "Stworzeniami"),
        Opt.choice("style", "Style", "Wygląd", "How the health looks", "Jak wygląda zdrowie", 0, "Hearts", "Serduszka", "Number", "Liczba", "Bar", "Pasek"),
        Opt.toggle("hurt", "Only when hurt", "Tylko ranni", "Hides health that is full", "Chowa zdrowie, gdy jest pełne", false),
        Opt.slider("size", "Size", "Wielkość", "Size over the heads", "Wielkość nad głowami", 50, 200, 10, 100, "%"),
        Opt.slider("far", "Distance", "Zasięg", "From how far you see it", "Z jak daleka je widać", 8, 64, 4, 32, " m"));
    public static final Addon LIGHTGRID = new Hidden("lightgrid", "Light grid", "Siatka jasności", "Colors blocks around you by light and shows where monsters can appear", "Koloruje bloki wokół według światła i pokazuje, gdzie mogą pojawić się potwory", false,
        Opt.choice("style", "Show", "Pokazuj", "What appears on the blocks", "Co widać na blokach", 2, "Squares", "Kwadraty", "Numbers", "Liczby", "Both", "Oba"),
        Opt.toggle("danger", "Only dangerous", "Tylko groźne", "Hides the places where monsters cannot appear", "Chowa miejsca, gdzie potwory się nie pojawią", false),
        Opt.slider("far", "Distance", "Zasięg", "How far around you", "Jak daleko wokół Ciebie", 4, 16, 1, 9, ""),
        Opt.slider("clear", "Transparency", "Przezroczystość", "Transparency of the squares", "Przezroczystość kwadratów", 0, 90, 5, 30, "%"),
        Opt.color("always", "Monsters at any time", "Potwory o każdej porze", "Dark places", "Ciemne miejsca", 0xFFEF4444),
        Opt.color("night", "Monsters only at night", "Potwory tylko w nocy", "Places lit only by the sky", "Miejsca oświetlone tylko przez niebo", 0xFFFACC15),
        Opt.color("safe", "Safe", "Bezpiecznie", "Enough light from torches", "Dość światła z pochodni", 0xFF4ADE80));
    public static final Addon BRIGHT = new Hidden("bright", "Full brightness", "Pełna jasność", "You see well at night and in caves", "Widzisz dobrze w nocy i w jaskiniach", false,
        Opt.slider("power", "Strength", "Siła", "How much brighter", "Jak mocno rozjaśnia", 10, 100, 5, 100, "%"));
    public static final Addon TIME = new Hidden("time", "Own time of day", "Własna pora dnia", "Changes the sky only for you", "Zmienia niebo tylko u Ciebie", false,
        Opt.slider("hour", "Hour", "Godzina", "Time of day you want to see", "Pora dnia, którą chcesz widzieć", 0, 23, 1, 12, ":00"));
    public static final Addon RAIN = new Hidden("rain", "No rain", "Bez deszczu", "Does not draw rain and snow", "Nie rysuje deszczu i śniegu", false);
    public static final Addon FIRE = new Hidden("fire", "Low fire", "Niski ogień", "Fire covers less of the screen when you burn", "Gdy płoniesz, ogień mniej zasłania ekran", false,
        Opt.slider("low", "How low", "Jak nisko", "The more, the less fire you see", "Im więcej, tym mniej ognia widać", 10, 50, 5, 30, "%"));
    public static final Addon PUMPKIN = new Hidden("pumpkin", "No pumpkin frame", "Dynia bez ramki", "A pumpkin on your head does not cover the view", "Dynia na głowie nie zasłania widoku", false);
    public static final Addon SCORES = new Hidden("scores", "Hide scoreboard", "Ukryj tabelę", "Hides the server table on the right side", "Chowa tabelę serwera z prawej strony ekranu", false);
    public static final Addon BOSS = new Hidden("boss", "Hide boss bar", "Ukryj pasek bossa", "Hides the bars at the top of the screen", "Chowa paski u góry ekranu", false);
    public static final Addon TOASTS = new Hidden("toasts", "Hide pop-ups", "Bez powiadomień", "Hides recipe and advancement pop-ups in the corner", "Chowa okienka przepisów i osiągnięć w rogu", false);
    public static final Addon CHATTIME = new Hidden("chattime", "Time in chat", "Godzina na czacie", "Adds the time before every message", "Dodaje godzinę przed każdą wiadomością", false);
    public static final Addon CHATCOPY = new Hidden("chatcopy", "Copy from chat", "Kopiowanie z czatu", "With the chat open, click a message to copy it. Ctrl + click adds the next one", "Przy otwartym czacie kliknij wiadomość, żeby ją skopiować. Ctrl + klik dokłada kolejną", true,
        Opt.choice("button", "Mouse button", "Przycisk myszy", "Links in messages still open with the left button", "Linki w wiadomościach nadal otwiera lewy przycisk", 0, "Left or right", "Lewy lub prawy", "Right", "Prawy", "Left", "Lewy"));
    public static final Addon TABPING = new Hidden("tabping", "Ping in numbers", "Ping w liczbach", "The player list shows numbers instead of bars", "Lista graczy pokazuje liczby zamiast kresek", false);
    public static final Addon OWNNAME = new Hidden("ownname", "Own nickname", "Własny nick", "You see your own nickname in third person", "Widzisz swój nick w widoku zza postaci", false);
    public static final List<Addon> ALL = List.of(FPS, PING, CPS, COORDS, BIOME, KEYS, ARMOR, EFFECTS, CLOCK, SESSION, COMPASS, SPEED, DAY, COUNT, TARGET, LIGHT, DEATH, MEMORY, SERVER, COMBO, REACH, FOOD, ARROWS,
        ZOOM, FREELOOK, WAYPOINTS, SPRINT, CROSSHAIR, OUTLINE, HITBOX, DAMAGE, HEARTS, LIGHTGRID, BRIGHT, TIME, RAIN, FIRE, PUMPKIN, SCORES, BOSS, TOASTS, CHATTIME, CHATCOPY, TABPING, OWNNAME);

    public final String id;
    /** Czy rysuje coś na ekranie gry (ma położenie). */
    public final boolean visible;
    private final boolean startOn;
    private final double startX, startY;
    public boolean on;
    public double x, y;
    /** Skrót, który włącza i wyłącza dodatek. */
    public InputConstants.Key key = InputConstants.UNKNOWN;
    final List<Opt> opts = new ArrayList<>();

    Addon(String id, boolean visible, boolean on, double x, double y, Opt... opts) {
        this.id = id;
        this.visible = visible;
        this.on = startOn = on;
        this.x = startX = x;
        this.y = startY = y;
        this.opts.addAll(List.of(opts));
        if (visible) this.opts.addAll(List.of(
            Opt.choice("skin", "Bubble style", "Wygląd chmurki", "How the background looks", "Jak wygląda tło dodatku", 0,
                "Plain", "Zwykła", "Border", "Ramka", "Glow", "Poświata", "Glass", "Szkło", "Aurora", "Zorza", "Rainbow border", "Tęczowa ramka", "Rainbow", "Tęcza", "Underline", "Podkreślenie", "Minecraft", "Minecraft"),
            Opt.toggle("rainbow", "Rainbow text", "Tęczowy tekst", "The text slowly changes color", "Tekst powoli zmienia kolory", false),
            Opt.slider("size", "Size", "Rozmiar", "Size of the whole add-on", "Wielkość całego dodatku", 50, 300, 5, 100, "%"),
            Opt.slider("clear", "Background transparency", "Przezroczystość tła", "100 removes the background", "100 całkiem usuwa tło", 0, 100, 5, 40, "%"),
            Opt.slider("corner", "Rounded corners", "Zaokrąglenie rogów", "0 gives square corners", "0 daje kwadratowe rogi", 0, 10, 1, 5, ""),
            Opt.color("color", "Text color", "Kolor tekstu", "Color of letters and numbers", "Kolor liter i cyfr", Look.COLORS[0]),
            Opt.color("back", "Background color", "Kolor tła", "Color under the text", "Kolor pod tekstem", 0xFF0A0D18)));
    }

    /** Ustawienie o podanej nazwie; nazwy są stałe w kodzie, więc brak oznacza błąd w modzie. */
    public final Opt opt(String id) {
        for (Opt o : opts) if (o.id.equals(id)) return o;
        throw new IllegalArgumentException(this.id + "." + id);
    }

    abstract String name();
    abstract String about();
    /** Klawisz z ustawień gry, jeśli dodatek działa tylko wtedy, gdy się go użyje. */
    KeyMapping mapping() { return this == ZOOM ? Zorza.zoomKey : this == FREELOOK ? Zorza.lookKey : this == WAYPOINTS ? Zorza.wayKey : null; }
    /** Wymiary i rysunek w pikselach; pióro ma już ustawiony rozmiar dodatku. */
    float width(Pen p) { return 0; }
    float height(Pen p) { return 0; }
    void paint(Pen p, float x, float y) {}

    final void resetPlace() {
        x = startX;
        y = startY;
    }

    final void resetLook() { opts.forEach(Opt::reset); }

    /** Czy opcja ma znaczenie przy obecnych ustawieniach; pozostałych menu nie pokazuje. */
    boolean uses(Opt o) { return true; }
    final int text() { return visible && opt("rainbow").on() ? Pen.rainbow(0, 0.45f) : opt("color").v; }
    final int soft() { return Pen.alpha(text(), 0.62); }
    final int back() { return Pen.alpha(opt("back").v, 1 - opt("clear").v / 100.0); }
    final float corner(Pen p) { return opt("corner").v * p.u; }

    /** Tło dodatku w wybranym wyglądzie. */
    final void plate(Pen p, float x, float y, float w, float h) {
        double full = 1 - opt("clear").v / 100.0;
        float r = corner(p);
        int line = Math.max(1, Math.round(p.u));
        int accent = Look.accent();
        switch (opt("skin").v) {
            case 1 -> {
                p.round(x, y, w, h, r, back());
                p.ring(x, y, w, h, r, line, at -> accent);
            }
            case 2 -> {
                for (int i = 4; i > 0; i--) p.round(x - i * p.u, y - i * p.u, w + 2 * i * p.u, h + 2 * i * p.u, r + i * p.u, Pen.alpha(accent, 0.10));
                p.round(x, y, w, h, r, back());
            }
            case 3 -> {
                p.round(x, y, w, h, r, Pen.alpha(Pen.mix(opt("back").v, 0xFFFFFFFF, 0.35), full * 0.6));
                p.ring(x, y, w, h, r, line, at -> 0x50FFFFFF);
                p.rect(x + Math.max(r, line), y + line, w - 2 * Math.max(r, line), line, 0x60FFFFFF);
            }
            case 4 -> p.round(x, y, w, h, r, Pen.alpha(Pen.mix(accent, 0xFF0A0D18, 0.45), full + 0.2), Pen.alpha(Pen.mix(0xFF8B5CF6, 0xFF0A0D18, 0.35), full + 0.2));
            case 5 -> {
                p.round(x, y, w, h, r, back());
                p.ring(x, y, w, h, r, Math.max(line, Math.round(1.3f * p.u)), at -> Pen.rainbow(at / (160 * p.u), 0.75f));
            }
            case 6 -> p.sweep(x, y, w, h, r, at -> Pen.alpha(Pen.mix(Pen.rainbow(at / (160 * p.u), 0.8f), 0xFF0A0D18, 0.62), full + 0.2));
            case 7 -> {
                p.round(x, y, w, h, r, back());
                p.round(x + Math.max(r, 2 * line), y + h - 2 * line, w - 2 * Math.max(r, 2 * line), 1.5f * line, line, accent);
            }
            case 8 -> { // jak okienko z opisem przedmiotu w grze
                int dark = Pen.alpha(0xFF100010, Math.min(1, full + 0.3));
                p.rect(x + line, y, w - 2 * line, h, dark);
                p.rect(x, y + line, line, h - 2 * line, dark);
                p.rect(x + w - line, y + line, line, h - 2 * line, dark);
                int top = 0xB05000FF, low = 0xB028007F;
                p.rect(x + line, y + line, w - 2 * line, line, top);
                p.rect(x + line, y + h - 2 * line, w - 2 * line, line, low);
                p.g.fillGradient(Math.round(x + line), Math.round(y + 2 * line), Math.round(x + 2 * line), Math.round(y + h - 2 * line), top, low);
                p.g.fillGradient(Math.round(x + w - 2 * line), Math.round(y + 2 * line), Math.round(x + w - line), Math.round(y + h - 2 * line), top, low);
            }
            default -> p.round(x, y, w, h, r, back());
        }
    }

    final Pen pen(Pen p) {
        p.u = p.gui * opt("size").v / 100f;
        p.smooth = Look.SMOOTH.on();
        return p;
    }
    final float left(Pen p) { return Math.round(x * Math.max(0, p.width - width(pen(p)))); }
    final float top(Pen p) { return Math.round(y * Math.max(0, p.height - height(pen(p)))); }

    final void moveTo(Pen p, double left, double top) {
        x = Math.clamp(left / Math.max(1, p.width - width(pen(p))), 0, 1);
        y = Math.clamp(top / Math.max(1, p.height - height(pen(p))), 0, 1);
    }

    /**
     * F1 chowa dodatki, a F3 ma własne napisy w tym samym miejscu; nasze menu rysuje dodatki samo.
     * Pytamy o samo okno F3, bo „showDebugScreen” jest prawdą także przy włączonych hitboxach.
     */
    public static boolean shown() {
        return mc().player != null && !mc().gui.hud.isHidden() && !mc().debugEntries.isOverlayVisible() && !(mc().gui.screen() instanceof ZorzaScreen);
    }

    public static void drawAll(GuiGraphicsExtractor g) {
        LEFT.update(mc().options.keyAttack.isDown());
        RIGHT.update(mc().options.keyUse.isDown());
        if (!sample && ZOOM.opt("hud").on() && Zoom.held()) return;
        try (Pen p = new Pen(g)) {
            for (Addon a : ALL) {
                if (!a.on || !a.visible) continue;
                try {
                    a.paint(a.pen(p), a.left(p), a.top(p));
                } catch (RuntimeException e) {
                    // zepsuty dodatek się wyłącza, zamiast zamykać grę
                    a.on = false;
                    System.err.println("[Zorza] " + a.id + ": " + e);
                }
            }
            p.smooth = true;
            if (!sample) Note.paint(p);
        }
    }

    public static void tabPing(GuiGraphicsExtractor g, int right, int middle, int ping) {
        try (Pen p = new Pen(g)) {
            String s = ping < 0 ? "?" : "" + Math.min(ping, 9999);
            int color = ping < 0 ? Look.MUTED : ping < 100 ? 0xFF3DDC97 : ping < 250 ? 0xFFFACC15 : 0xFFFB7185;
            p.text(s, right * p.gui - p.width(s, 6, true), middle * p.gui, 6, true, color);
        }
    }

    private static Minecraft mc() { return Minecraft.getInstance(); }

    private static String side() {
        var p = mc().player;
        return p == null ? "" : switch (p.getDirection()) {
            case NORTH -> t("N", "Pn");
            case SOUTH -> t("S", "Pd");
            case EAST -> t("E", "Wsch");
            case WEST -> t("W", "Zach");
            default -> "";
        };
    }

    /** Dodatek, który zmienia samą grę i nie ma miejsca na ekranie. */
    private static final class Hidden extends Addon {
        private final String en, pl, aboutEn, aboutPl;
        Hidden(String id, String en, String pl, String aboutEn, String aboutPl, boolean on, Opt... opts) {
            super(id, false, on, 0, 0, opts);
            this.en = en;
            this.pl = pl;
            this.aboutEn = aboutEn;
            this.aboutPl = aboutPl;
        }
        String name() { return t(en, pl); }
        String about() { return t(aboutEn, aboutPl); }
    }

    /** Jedna linijka: wartość i przygaszona jednostka. */
    private static final class Line extends Addon {
        private final String en, pl, aboutEn, aboutPl;
        private final Supplier<String> value, unit;
        Line(String id, String en, String pl, String aboutEn, String aboutPl, boolean on, double x, double y, Supplier<String> value, Supplier<String> unit) {
            super(id, true, on, x, y);
            this.en = en;
            this.pl = pl;
            this.aboutEn = aboutEn;
            this.aboutPl = aboutPl;
            this.value = value;
            this.unit = unit;
        }
        String name() { return t(en, pl); }
        String about() { return t(aboutEn, aboutPl); }
        private String value() {
            String v = value.get();
            return v.isEmpty() && sample ? "—" : v;
        }
        float width(Pen p) {
            String n = unit.get(), v = value();
            return v.isEmpty() ? 0 : p.width(v, 9, true) + (n.isEmpty() ? 0 : 3 * p.u + p.width(n, 8, false)) + 12 * p.u;
        }
        float height(Pen p) { return 16 * p.u; }
        void paint(Pen p, float x, float y) {
            String v = value(), n = unit.get();
            if (v.isEmpty()) return;
            plate(p, x, y, width(p), height(p));
            p.text(v, x + 6 * p.u, y + 8 * p.u, 9, true, text());
            if (!n.isEmpty()) p.text(n, x + 9 * p.u + p.width(v, 9, true), y + 8 * p.u, 8, false, soft());
        }
    }

    /** Kompas w trzech wyglądach: pasek przesuwający się z obrotem gracza, obracana tarcza i mała plakietka. */
    private static final class Compass extends Addon {
        Compass() {
            super("compass", true, false, 0.5, 0.012,
                Opt.choice("style", "Style", "Wygląd", "What the compass looks like", "Jak wygląda kompas", 0, "Strip", "Pasek", "Dial", "Tarcza", "Badge", "Plakietka"),
                Opt.toggle("angle", "Exact angle", "Dokładny kąt", "Shows the direction in degrees; north is 0°", "Pokazuje kierunek w stopniach; północ to 0°", true),
                Opt.choice("scale", "Between directions", "Podziałka", "What is shown between the main directions", "Co widać między głównymi stronami świata", 0,
                    "Lines", "Kreski", "Directions", "Kierunki pośrednie", "Degrees", "Stopnie"),
                Opt.slider("length", "Length", "Długość", "Length of the strip", "Długość paska", 80, 300, 10, 180, ""),
                Opt.toggle("plate", "Background", "Tło", "Dark background under the strip", "Ciemne tło pod paskiem", false));
        }
        String name() { return t("Compass", "Kompas"); }
        String about() { return t("Directions of the world and the angle in degrees", "Strony świata i kąt w stopniach"); }
        boolean uses(Opt o) { return opt("style").v == 0 || !(o.id.equals("scale") || o.id.equals("length") || o.id.equals("plate")); }

        private static String[] names() { return new String[]{t("N", "Pn"), t("NE", "Pn-W"), t("E", "Wsch"), t("SE", "Pd-W"), t("S", "Pd"), t("SW", "Pd-Z"), t("W", "Zach"), t("NW", "Pn-Z")}; }
        private static double heading() { return mc().player == null ? 0 : ((mc().player.getYRot() + 180) % 360 + 360) % 360; }
        private static String degrees(double heading) { return Math.round(heading) % 360 + "°"; }
        private static float widest(Pen p) {
            float w = 0;
            for (String s : names()) w = Math.max(w, p.width(s, 9, true));
            return w;
        }

        float width(Pen p) {
            return switch (opt("style").v) {
                case 0 -> opt("length").v * p.u;
                case 1 -> 64 * p.u;
                default -> 26 * p.u + widest(p) + (opt("angle").on() ? 4 * p.u + p.width("360°", 9, false) : 0); // stała szerokość, żeby plakietka nie skakała
            };
        }
        float height(Pen p) {
            return switch (opt("style").v) {
                case 0 -> (opt("angle").on() ? 31 : 20) * p.u;
                case 1 -> 64 * p.u;
                default -> 16 * p.u;
            };
        }
        void paint(Pen p, float x, float y) {
            double heading = heading();
            switch (opt("style").v) {
                case 0 -> strip(p, x, y, heading);
                case 1 -> dial(p, x + 32 * p.u, y + 32 * p.u, heading);
                default -> badge(p, x, y, heading);
            }
        }

        /** Napis z cieniem, czytelny także bez tła. */
        private void shadowed(Pen p, String s, float x, float y, float size, boolean bold, int color) {
            float d = Math.max(1, p.u * 0.6f);
            if (!opt("plate").on()) p.center(s, x + d, y + d, size, bold, Pen.alpha(0xB0000000, (color >>> 24) / 255.0));
            p.center(s, x, y, size, bold, color);
        }

        private void strip(Pen p, float x, float y, double heading) {
            float w = width(p), mid = x + w / 2, row = y + 13 * p.u;
            boolean plate = opt("plate").on();
            if (plate) plate(p, x, y, w, height(p));
            String[] names = names();
            int scale = opt("scale").v;
            double range = opt("length").v / 2.0; // jeden stopień to zawsze tyle samo miejsca
            for (int a = 0; a < 360; a += 15) {
                double off = (a - heading + 540) % 360 - 180;
                if (Math.abs(off) > range - 4) continue;
                float at = mid + (float) off * p.u;
                double light = Math.pow(Math.min(1, (range - Math.abs(off)) / (range * 0.55)), 1.4);
                int main = Pen.alpha(a == 0 ? Look.accent() : text(), light), soft = Pen.alpha(text(), 0.75 * light);
                if (a % 90 == 0) shadowed(p, names[a / 45], at, row, 10, true, main);
                else if (a % 45 == 0 && scale > 0) shadowed(p, scale == 1 ? names[a / 45] : "" + a, at, row, 7, false, soft);
                else if (a % 90 != 15 && a % 90 != 75) { // tuż obok liter kreski by na nie wchodziły
                    float h = (a % 45 == 0 ? 8 : 4) * p.u, t = Math.max(1, Math.round(p.u * 0.9f)), d = Math.max(1, p.u * 0.6f);
                    if (!plate) p.rect(at - t / 2f + d, row - h / 2 + d, t, h, Pen.alpha(0x90000000, light));
                    p.rect(at - t / 2f, row - h / 2, t, h, soft);
                }
            }
            p.arrow(mid, y + 3.5f * p.u, 6 * p.u, 180, Look.accent());
            if (opt("angle").on()) shadowed(p, degrees(heading), mid, y + 25 * p.u, 9, true, text());
        }

        private void dial(Pen p, float x, float y, double heading) {
            p.disc(x, y, 32 * p.u, Pen.alpha(text(), 0.22));
            p.disc(x, y, 31 * p.u, back() | 0x01000000);
            String[] names = names();
            for (int a = 0; a < 360; a += 15) {
                double r = Math.toRadians(a - heading), sin = Math.sin(r), cos = Math.cos(r);
                if (a % 90 == 0) p.center(names[a / 45], x + (float) sin * 21 * p.u, y - (float) cos * 22 * p.u, 8, true, a == 0 ? Look.accent() : text());
                else {
                    float dot = (a % 45 == 0 ? 1.3f : 0.7f) * p.u;
                    p.disc(x + (float) sin * 26 * p.u, y - (float) cos * 26 * p.u, dot, soft());
                }
            }
            p.arrow(x, y - 30 * p.u, 7 * p.u, 180, Look.accent());
            p.center(opt("angle").on() ? degrees(heading) : names[(int) Math.round(heading / 45) % 8], x, y, 11, true, text());
        }

        private void badge(Pen p, float x, float y, double heading) {
            plate(p, x, y, width(p), height(p));
            p.arrow(x + 10.5f * p.u, y + 8 * p.u, 10 * p.u, -heading, Look.accent()); // zawsze wskazuje północ
            p.text(names()[(int) Math.round(heading / 45) % 8], x + 19 * p.u, y + 8 * p.u, 9, true, text());
            if (opt("angle").on()) {
                String s = degrees(heading);
                p.text(s, x + width(p) - 6 * p.u - p.width(s, 9, false), y + 8 * p.u, 9, false, soft());
            }
        }
    }

    public static int outlineColor() { return Pen.alpha(OUTLINE.text(), 1 - OUTLINE.opt("clear").v / 100.0); }

    public static void crosshair(GuiGraphicsExtractor g) {
        try (Pen p = new Pen(g)) { crosshair(p, p.width / 2f, p.height / 2f); }
    }

    static void crosshair(Pen p, float x, float y) {
        Addon a = CROSSHAIR;
        int c = Pen.alpha(a.text(), 1 - a.opt("clear").v / 100.0);
        float u = p.gui * a.opt("size").v / 100f;
        int edge = Math.max(1, Math.round(u / 2));
        if (a.opt("edge").on()) crosshair(p, x, y, u, edge, Pen.alpha(0xFF000000, (c >>> 24) / 255.0 * 0.7));
        crosshair(p, x, y, u, 0, c);
    }

    private static void crosshair(Pen p, float x, float y, float u, int e, int c) {
        int s = CROSSHAIR.opt("extra").v, t = Math.max(1, Math.round(u)), len = Math.round(4 * u), gap = Math.round(CROSSHAIR.opt("gap").v * u), l = Math.round(x - t / 2f), o = Math.round(y - t / 2f);
        if (s == 0 || s == 1 || s == 4) {
            p.rect(l - gap - len - e, o - e, len + 2 * e, t + 2 * e, c);
            p.rect(l + t + gap - e, o - e, len + 2 * e, t + 2 * e, c);
            p.rect(l - e, o + t + gap - e, t + 2 * e, len + 2 * e, c);
            if (s != 4) p.rect(l - e, o - gap - len - e, t + 2 * e, len + 2 * e, c);
            if (s == 1 || gap == 0) p.rect(l - e, o - e, t + 2 * e, t + 2 * e, c);
        } else {
            int d = Math.max(2, Math.round(2 * u)) + 2 * e;
            p.round(x - d / 2f, y - d / 2f, d, d, d / 2f, c);
        }
        if (s != 3) return;
        double r = (3 + CROSSHAIR.opt("gap").v) * u;
        int n = (int) Math.ceil(r + t + e);
        for (int i = -n; i <= n; i++)
            for (int j = -n; j <= n; j++) {
                double part = t / 2.0 + e + 0.5 - Math.abs(Math.hypot(i, j) - r);
                if (part > 0.03) p.rect(Math.round(x) + i, Math.round(y) + j, 1, 1, Pen.alpha(c, part));
            }
    }

    /** Serwer, na którym gra gracz: logo z listy serwerów, nazwa albo adres. */
    private static final class Server extends Addon {
        Server() {
            super("server", true, false, 0.8, 0.17,
                Opt.choice("show", "What to show", "Co pokazywać", "The logo appears if the server is on your server list", "Logo pojawi się, jeśli serwer jest na Twojej liście serwerów", 0,
                    "Logo and address", "Logo i adres", "Logo and name", "Logo i nazwa", "Logo", "Samo logo", "Address", "Sam adres"),
                Opt.slider("logo", "Logo size", "Wielkość logo", "Compared to the text", "W porównaniu z tekstem", 50, 300, 10, 100, "%"));
        }
        String name() { return t("Server", "Serwer"); }
        String about() { return t("Logo and address of the server you are on", "Logo i adres serwera, na którym grasz"); }
        private float logo(Pen p) { return opt("show").v == 3 ? 0 : 16 * opt("logo").v / 100f * p.u; }
        private String label() {
            var s = ServerLogo.server();
            return switch (opt("show").v) {
                case 2 -> "";
                case 1 -> s == null ? t("Singleplayer", "Gra jednoosobowa") : s.name;
                default -> s == null ? t("Singleplayer", "Gra jednoosobowa") : s.ip;
            };
        }
        float width(Pen p) {
            float l = logo(p), w = p.width(label(), 9, true);
            return l + w + (l > 0 && w > 0 ? 5 * p.u : 0) + (w > 0 ? 9 : 6) * p.u;
        }
        float height(Pen p) { return Math.max(16 * p.u, logo(p) + 6 * p.u); }
        void paint(Pen p, float x, float y) {
            float l = logo(p), h = height(p);
            plate(p, x, y, width(p), h);
            float at = x + 3 * p.u;
            if (l > 0) {
                int s = Math.round(l), lx = Math.round(at), ly = Math.round(y + (h - s) / 2);
                var icon = ServerLogo.texture();
                if (icon != null) p.g.blit(GuiPipeline.TEXTURED, icon, lx, ly, 0, 0, s, s, 64, 64, 64, 64, 0xFFFFFFFF);
                else {
                    p.round(lx, ly, s, s, s / 4f, Look.accent(), Pen.mix(Look.accent(), 0xFF8B5CF6, 0.75));
                    p.icon("server", lx + s * 0.15f, ly + s * 0.15f, s * 0.7f, Look.DARK);
                }
                at += l + 5 * p.u;
            } else at += 3 * p.u;
            p.text(label(), at, y + h / 2, 9, true, text());
        }
    }

    private static final class Keys extends Addon {
        private static final int S = 20, GAP = 2, W = 3 * S + 2 * GAP;
        Keys() { super("keys", true, false, 0.008, 0.64); }
        String name() { return t("Keys", "Klawisze"); }
        String about() { return t("Shows the keys you press", "Pokazuje wciśnięte klawisze"); }
        float width(Pen p) { return W * p.u; }
        float height(Pen p) { return (3 * (S + GAP) + 11) * p.u; }
        void paint(Pen p, float x, float y) {
            var o = mc().options;
            int step = S + GAP;
            float half = (W - GAP) / 2f;
            key(p, x, y, step, 0, S, S, o.keyUp.getTranslatedKeyMessage().getString(), o.keyUp.isDown());
            key(p, x, y, 0, step, S, S, o.keyLeft.getTranslatedKeyMessage().getString(), o.keyLeft.isDown());
            key(p, x, y, step, step, S, S, o.keyDown.getTranslatedKeyMessage().getString(), o.keyDown.isDown());
            key(p, x, y, 2 * step, step, S, S, o.keyRight.getTranslatedKeyMessage().getString(), o.keyRight.isDown());
            key(p, x, y, 0, 2 * step, half, S, t("LMB", "LPM"), o.keyAttack.isDown());
            key(p, x, y, half + GAP, 2 * step, half, S, t("RMB", "PPM"), o.keyUse.isDown());
            key(p, x, y, 0, 3 * step, W, 11, "", o.keyJump.isDown());
            p.round(x + 20 * p.u, y + (3 * step + 4.5f) * p.u, (W - 40) * p.u, 2 * p.u, p.u, o.keyJump.isDown() ? Look.DARK : text());
        }
        private void key(Pen p, float ox, float oy, float kx, float ky, float w, float h, String label, boolean down) {
            float x = ox + kx * p.u, y = oy + ky * p.u;
            if (down) p.round(x, y, w * p.u, h * p.u, corner(p), Look.accent());
            else plate(p, x, y, w * p.u, h * p.u);
            if (!label.isEmpty()) p.center(p.width(label, 9, true) > (w - 4) * p.u ? label.substring(0, 1) : label, x + w * p.u / 2, y + h * p.u / 2, 9, true, down ? Look.DARK : text());
        }
    }

    private static final class Armor extends Addon {
        private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND};
        Armor() { super("armor", true, false, 0.992, 0.72); }
        String name() { return t("Armor", "Zbroja"); }
        String about() { return t("Armor and held item with durability", "Zbroja i przedmiot w ręce z wytrzymałością"); }
        private List<ItemStack> items() {
            List<ItemStack> out = new ArrayList<>();
            if (mc().player != null) for (EquipmentSlot s : SLOTS) if (!mc().player.getItemBySlot(s).isEmpty()) out.add(mc().player.getItemBySlot(s));
            // przed wejściem do świata gra nie zna jeszcze przedmiotów
            if (out.isEmpty() && sample && mc().level != null) for (var i : List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)) out.add(new ItemStack(i));
            return out;
        }
        private static String left(ItemStack i) { return i.isDamageableItem() ? (i.getMaxDamage() - i.getDamageValue()) * 100 / i.getMaxDamage() + "%" : i.getCount() > 1 ? "" + i.getCount() : ""; }
        float width(Pen p) { return items().isEmpty() ? 0 : 52 * p.u; }
        float height(Pen p) { return items().isEmpty() ? 0 : (items().size() * 18 + 4) * p.u; }
        void paint(Pen p, float x, float y) {
            List<ItemStack> items = items();
            if (items.isEmpty()) return;
            plate(p, x, y, width(p), height(p));
            for (int i = 0; i < items.size(); i++) {
                ItemStack item = items.get(i);
                float ry = y + (3 + i * 18) * p.u;
                p.g.pose().pushMatrix();
                p.g.pose().translate(x + 4 * p.u, ry);
                p.g.pose().scale(p.u);
                p.g.item(item, 0, 0);
                p.g.pose().popMatrix();
                int part = item.isDamageableItem() ? (item.getMaxDamage() - item.getDamageValue()) * 100 / item.getMaxDamage() : 100;
                p.text(left(item), x + 23 * p.u, ry + 8 * p.u, 9, true, part <= 10 ? 0xFFFB7185 : part <= 30 ? 0xFFFACC15 : text());
            }
        }
    }

    private static final class Effects extends Addon {
        Effects() { super("effects", true, false, 0.992, 0.22); }
        String name() { return t("Effects", "Mikstury"); }
        String about() { return t("Active effects and time left", "Aktywne efekty i pozostały czas"); }
        private List<MobEffectInstance> list() {
            List<MobEffectInstance> out = mc().player == null ? new ArrayList<>() : new ArrayList<>(mc().player.getActiveEffects());
            out.removeIf(e -> !e.showIcon());
            if (out.isEmpty() && sample) out.add(new MobEffectInstance(MobEffects.SPEED, 1800, 1));
            return out;
        }
        private static String label(MobEffectInstance e) {
            String[] level = {"", " II", " III", " IV", " V"};
            return e.getEffect().value().getDisplayName().getString() + (e.getAmplifier() < level.length ? level[Math.max(0, e.getAmplifier())] : " " + (e.getAmplifier() + 1));
        }
        private static String time(MobEffectInstance e) {
            int s = e.getDuration() / 20;
            return e.isInfiniteDuration() ? t("no limit", "bez końca") : "%d:%02d".formatted(s / 60, s % 60);
        }
        float width(Pen p) {
            float w = 0;
            for (var e : list()) w = Math.max(w, Math.max(p.width(label(e), 9, true), p.width(time(e), 8, false)) + 32 * p.u);
            return w;
        }
        float height(Pen p) { return list().isEmpty() ? 0 : (list().size() * 23 + 3) * p.u; }
        void paint(Pen p, float x, float y) {
            List<MobEffectInstance> list = list();
            if (list.isEmpty()) return;
            plate(p, x, y, width(p), height(p));
            for (int i = 0; i < list.size(); i++) {
                float ry = y + (3 + i * 23) * p.u;
                int s = Math.round(18 * p.u);
                p.g.blitSprite(GuiPipeline.TEXTURED, Hud.getMobEffectSprite(list.get(i).getEffect()), Math.round(x + 5 * p.u), Math.round(ry + p.u), s, s);
                p.text(label(list.get(i)), x + 27 * p.u, ry + 5.5f * p.u, 9, true, text());
                p.text(time(list.get(i)), x + 27 * p.u, ry + 15 * p.u, 8, false, soft());
            }
        }
    }

    /** Liczy naciśnięcia z ostatniej sekundy. */
    private static final class Clicks {
        private final ArrayDeque<Long> times = new ArrayDeque<>();
        private boolean was;
        void update(boolean down) {
            long now = System.nanoTime();
            if (down && !was) times.add(now);
            was = down;
            while (!times.isEmpty() && now - times.peek() > 1_000_000_000L) times.poll();
        }
        int count() { return times.size(); }
    }
}
