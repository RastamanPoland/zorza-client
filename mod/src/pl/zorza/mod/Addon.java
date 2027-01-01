package pl.zorza.mod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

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
            long time = mc().level.getOverworldClockTime(), hour = (time + 6000) % 24000;
            return "%02d:%02d".formatted(hour / 1000, hour % 1000 * 60 / 1000);
        }, () -> t("day ", "dzień ") + (mc().level == null ? 1 : mc().level.getOverworldClockTime() / 24000 + 1));
    public static final Addon COUNT = new Line("count", "Item count", "Liczba sztuk", "How many of the held item you carry", "Ile masz przy sobie tego, co trzymasz", false, 0.2, 0.25,
        () -> {
            var p = mc().player;
            if (p == null || p.getMainHandItem().isEmpty()) return "";
            int n = 0;
            for (int i = 0; i < p.getInventory().getContainerSize(); i++)
                if (p.getInventory().getItem(i).is(p.getMainHandItem().getItem())) n += p.getInventory().getItem(i).getCount();
            return "" + n;
        }, () -> mc().player == null || mc().player.getMainHandItem().isEmpty() ? "" : mc().player.getMainHandItem().getHoverName().getString());
    public static final Addon TARGET = new Line("target", "Looking at", "Patrzysz na", "Name of the block in front of you", "Nazwa bloku, na który patrzysz", false, 0.5, 0.11,
        () -> mc().level != null && mc().hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
            ? mc().level.getBlockState(hit.getBlockPos()).getBlock().getName().getString() : "", () -> "");
    public static final Addon LIGHT = new Line("light", "Light level", "Poziom światła", "Light from torches where you stand; monsters appear at 0", "Światło pochodni tam, gdzie stoisz; potwory pojawiają się przy 0", false, 0.992, 0.09,
        () -> mc().player == null || mc().level == null ? "15" : "" + mc().level.getBrightness(LightLayer.BLOCK, mc().player.blockPosition()), () -> t("light", "światło"));
    public static final Addon MEMORY = new Line("memory", "Memory", "Pamięć", "Memory used by the game", "Pamięć zajęta przez grę", false, 0.992, 0.012,
        () -> {
            Runtime r = Runtime.getRuntime();
            return (r.totalMemory() - r.freeMemory()) * 100 / r.maxMemory() + "%";
        }, () -> "RAM");
    public static final Addon SERVER = new Line("server", "Server", "Serwer", "Address of the server you are on", "Adres serwera, na którym grasz", false, 0.8, 0.17,
        () -> mc().getCurrentServer() == null ? t("Singleplayer", "Gra jednoosobowa") : mc().getCurrentServer().ip, () -> "");
    public static final Addon DEATH = new Line("death", "Last death", "Miejsce śmierci", "Where you last died and how far it is", "Miejsce ostatniej śmierci i odległość do niego", false, 0.5, 0.19,
        () -> mc().player == null ? "" : mc().player.getLastDeathLocation().map(d -> d.pos().getX() + "  " + d.pos().getY() + "  " + d.pos().getZ()).orElse(""),
        () -> mc().player == null ? "" : mc().player.getLastDeathLocation().map(d -> !d.dimension().equals(mc().level.dimension()) ? t("other dimension", "inny wymiar")
            : Math.round(Math.sqrt(d.pos().distSqr(mc().player.blockPosition()))) + " m").orElse(""));
    public static final Addon ZOOM = new Hidden("zoom", "Zoom", "Przybliżenie") {
        { extra(2, 10, 4); }
        String about() {
            String key = Zorza.zoomKey.getTranslatedKeyMessage().getString();
            return t("Hold " + key + ", use the wheel to adjust", "Przytrzymaj " + key + ", kółko myszy zmienia siłę");
        }
    };
    public static final Addon CROSSHAIR = new Hidden("crosshair", "Crosshair", "Celownik") {
        { off(); extra(0, 4, 0); }
        String about() { return t("Your own shape, size and color", "Własny kształt, rozmiar i kolor"); }
    };
    public static final Addon OUTLINE = new Hidden("outline", "Block outline", "Ramka bloku") {
        { off(); }
        String about() { return t("Color and thickness of the frame around a block", "Kolor i grubość ramki wokół bloku"); }
    };
    public static final Addon BRIGHT = new Hidden("bright", "Full brightness", "Pełna jasność") {
        { off(); }
        String about() { return t("You see well at night and in caves", "Widzisz dobrze w nocy i w jaskiniach"); }
    };
    public static final Addon FIRE = new Hidden("fire", "Low fire", "Niski ogień") {
        { off(); }
        String about() { return t("Fire covers less of the screen when you burn", "Gdy płoniesz, ogień mniej zasłania ekran"); }
    };
    public static final Addon SCORES = new Hidden("scores", "Hide scoreboard", "Ukryj tabelę") {
        { off(); }
        String about() { return t("Hides the server table on the right side", "Chowa tabelę serwera z prawej strony ekranu"); }
    };
    public static final Addon SPRINT = new Hidden("sprint", "Auto sprint", "Auto sprint") {
        String about() { return t("Run without holding a key", "Biegasz bez trzymania klawisza"); }
    };
    public static final List<Addon> ALL = List.of(FPS, PING, CPS, COORDS, BIOME, KEYS, ARMOR, EFFECTS, CLOCK, SESSION, COMPASS, SPEED, DAY, COUNT, TARGET, LIGHT, DEATH, MEMORY, SERVER,
        ZOOM, SPRINT, CROSSHAIR, OUTLINE, BRIGHT, FIRE, SCORES);

    public final String id;
    /** Czy rysuje coś na ekranie gry (ma położenie i ustawienia wyglądu). */
    public final boolean visible;
    private final boolean startOn;
    private final double startX, startY;
    public boolean on;
    public double x, y;
    /** Przezroczystość tła i rozmiar w procentach oraz numer koloru z Look.COLORS. */
    public int clear = 40, size = 100, color, back;
    /** Dodatkowe ustawienie: siła przybliżenia albo kształt celownika. */
    public int extra, extraMin, extraMax;
    private int startExtra;

    Addon(String id, boolean visible, boolean on, double x, double y) {
        this.id = id;
        this.visible = visible;
        this.on = startOn = on;
        this.x = startX = x;
        this.y = startY = y;
    }

    abstract String name();
    abstract String about();
    /** Wymiary i rysunek w pikselach; pióro ma już ustawiony rozmiar dodatku. */
    float width(Pen p) { return 0; }
    float height(Pen p) { return 0; }
    void paint(Pen p, float x, float y) {}

    final void resetPlace() {
        x = startX;
        y = startY;
    }

    final void resetLook() {
        clear = 40;
        size = 100;
        color = back = 0;
        extra = startExtra;
        if (!visible) clear = 0;
    }

    final void extra(int min, int max, int start) {
        extraMin = min;
        extraMax = max;
        extra = startExtra = start;
    }

    /** Czy ma własną stronę ustawień. */
    final boolean gear() { return visible || this == ZOOM || this == CROSSHAIR || this == OUTLINE; }

    final int text() { return Look.COLORS[color]; }
    final int soft() { return Pen.alpha(text(), 0.62); }
    final int back() { return Pen.alpha(Look.back(back), 1 - clear / 100.0); }

    final Pen pen(Pen p) {
        p.u = p.gui * size / 100f;
        p.smooth = Look.smooth;
        return p;
    }
    final float left(Pen p) { return Math.round(x * Math.max(0, p.width - width(pen(p)))); }
    final float top(Pen p) { return Math.round(y * Math.max(0, p.height - height(pen(p)))); }

    final void moveTo(Pen p, double left, double top) {
        x = Math.clamp(left / Math.max(1, p.width - width(pen(p))), 0, 1);
        y = Math.clamp(top / Math.max(1, p.height - height(pen(p))), 0, 1);
    }

    public static void drawAll(GuiGraphicsExtractor g) {
        LEFT.update(mc().options.keyAttack.isDown());
        RIGHT.update(mc().options.keyUse.isDown());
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

    private abstract static class Hidden extends Addon {
        private final String en, pl;
        Hidden(String id, String en, String pl) {
            super(id, false, true, 0, 0);
            clear = 0;
            this.en = en;
            this.pl = pl;
        }
        final void off() { on = false; }
        String name() { return t(en, pl); }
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
            p.round(x, y, width(p), height(p), 5 * p.u, back());
            p.text(v, x + 6 * p.u, y + 8 * p.u, 9, true, text());
            if (!n.isEmpty()) p.text(n, x + 9 * p.u + p.width(v, 9, true), y + 8 * p.u, 8, false, soft());
        }
    }

    /** Pasek ze stronami świata, który przesuwa się razem z obrotem gracza. */
    private static final class Compass extends Addon {
        Compass() { super("compass", true, false, 0.5, 0.012); }
        String name() { return t("Compass", "Kompas"); }
        String about() { return t("Strip with the directions of the world", "Pasek ze stronami świata"); }
        float width(Pen p) { return 150 * p.u; }
        float height(Pen p) { return 20 * p.u; }
        void paint(Pen p, float x, float y) {
            float w = width(p), mid = x + w / 2;
            p.round(x, y, w, height(p), 5 * p.u, back());
            double yaw = mc().player == null ? 180 : mc().player.getYRot();
            String[] names = {t("S", "Pd"), t("W", "Zach"), t("N", "Pn"), t("E", "Wsch")};
            for (int a = 0; a < 360; a += 15) {
                double off = ((a - yaw) % 360 + 540) % 360 - 180;
                if (Math.abs(off) > 70) continue;
                float at = mid + (float) (off / 75 * w / 2);
                double light = Math.min(1, (74 - Math.abs(off)) / 25);
                if (a % 90 == 0) p.center(names[a / 90], at, y + 10 * p.u, 9, true, Pen.alpha(a == 180 ? Look.accent() : text(), light));
                else p.rect(at - p.u / 2, y + (a % 45 == 0 ? 7 : 8.5f) * p.u, p.u, (a % 45 == 0 ? 6 : 3) * p.u, Pen.alpha(soft(), light));
            }
            p.rect(mid - p.u / 2, y + p.u, p.u, 3 * p.u, Look.accent());
        }
    }

    public static int outlineColor() { return Pen.alpha(OUTLINE.text(), 1 - OUTLINE.clear / 100.0); }

    public static void crosshair(GuiGraphicsExtractor g) {
        try (Pen p = new Pen(g)) { crosshair(p, p.width / 2f, p.height / 2f); }
    }

    /** Kształty: krzyżyk, krzyżyk z kropką, kropka, kółko z kropką, litera T. */
    static void crosshair(Pen p, float x, float y) {
        Addon a = CROSSHAIR;
        int s = a.extra, c = Pen.alpha(a.text(), 1 - a.clear / 100.0);
        float u = p.gui * a.size / 100f;
        int t = Math.max(1, Math.round(u)), len = Math.round(4 * u), gap = Math.round((s == 0 ? 0 : 2) * u) , l = Math.round(x - t / 2f), o = Math.round(y - t / 2f);
        if (s == 0 || s == 1 || s == 4) {
            p.rect(l - gap - len, o, len, t, c);
            p.rect(l + t + gap, o, len, t, c);
            p.rect(l, o + t + gap, t, len, c);
            if (s != 4) p.rect(l, o - gap - len, t, len, c);
        }
        if (s == 0) p.rect(l, o, t, t, c);
        if (s == 1) p.rect(l, o, t, t, c);
        if (s == 2 || s == 3) {
            int d = Math.max(2, Math.round(2 * u));
            p.round(x - d / 2f, y - d / 2f, d, d, d / 2f, c);
        }
        if (s == 3) {
            double r = 5 * u;
            int n = (int) Math.ceil(r + 1);
            for (int i = -n; i <= n; i++)
                for (int j = -n; j <= n; j++) {
                    double edge = t / 2.0 + 0.5 - Math.abs(Math.hypot(i, j) - r);
                    if (edge > 0.03) p.rect(Math.round(x) + i, Math.round(y) + j, 1, 1, Pen.alpha(c, edge));
                }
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
            p.round(x, y, w * p.u, h * p.u, 5 * p.u, down ? Look.accent() : back());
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
            p.round(x, y, width(p), height(p), 5 * p.u, back());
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
            p.round(x, y, width(p), height(p), 5 * p.u, back());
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
