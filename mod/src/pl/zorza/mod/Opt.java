package pl.zorza.mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.function.IntConsumer;

import static pl.zorza.mod.Zorza.t;

/** Jedno ustawienie: suwak, przełącznik, wybór z listy albo kolor. Wartość zawsze mieści się w dozwolonym zakresie. */
public final class Opt {
    enum Kind { SLIDER, TOGGLE, CHOICE, COLOR }

    final String id;
    final Kind kind;
    private final String en, pl, aboutEn, aboutPl;
    final int min, max, step;
    int start;
    private String unit = "";
    private String[] namesEn, namesPl;
    private IntConsumer linked;
    public int v;

    private Opt(Kind kind, String id, String en, String pl, String aboutEn, String aboutPl, int min, int max, int step, int start) {
        this.kind = kind;
        this.id = id;
        this.en = en;
        this.pl = pl;
        this.aboutEn = aboutEn;
        this.aboutPl = aboutPl;
        this.min = min;
        this.max = max;
        this.step = step;
        v = this.start = start;
    }

    static Opt slider(String id, String en, String pl, String aboutEn, String aboutPl, int min, int max, int step, int start, String unit) {
        Opt o = new Opt(Kind.SLIDER, id, en, pl, aboutEn, aboutPl, min, max, step, start);
        o.unit = unit;
        return o;
    }

    static Opt toggle(String id, String en, String pl, String aboutEn, String aboutPl, boolean on) { return new Opt(Kind.TOGGLE, id, en, pl, aboutEn, aboutPl, 0, 1, 1, on ? 1 : 0); }

    static Opt color(String id, String en, String pl, String aboutEn, String aboutPl, int start) { return new Opt(Kind.COLOR, id, en, pl, aboutEn, aboutPl, 0, 0, 0, start); }

    /** „names” to na przemian nazwa angielska i polska. */
    static Opt choice(String id, String en, String pl, String aboutEn, String aboutPl, int start, String... names) {
        Opt o = new Opt(Kind.CHOICE, id, en, pl, aboutEn, aboutPl, 0, names.length / 2 - 1, 1, start);
        o.namesEn = new String[names.length / 2];
        o.namesPl = new String[names.length / 2];
        for (int i = 0; i < names.length; i++) (i % 2 == 0 ? o.namesEn : o.namesPl)[i / 2] = names[i];
        return o;
    }

    String name() { return t(en, pl); }
    String about() { return t(aboutEn, aboutPl); }
    public boolean on() { return v != 0; }
    void reset() { v = start; }

    void set(int value) {
        v = kind == Kind.COLOR ? value | 0xFF000000 : Math.clamp(value, min, max);
        if (linked != null) linked.accept(v);
    }

    /** Kopia z tą samą wartością, która przy zmianie woła „change” zamiast zmieniać oryginał. */
    Opt linked(IntConsumer change) {
        Opt o = new Opt(kind, id, en, pl, aboutEn, aboutPl, min, max, step, start);
        o.unit = unit;
        o.namesEn = namesEn;
        o.namesPl = namesPl;
        o.v = v;
        o.linked = change;
        return o;
    }

    String show() {
        return switch (kind) {
            case SLIDER -> v + unit;
            case CHOICE -> t(namesEn[v], namesPl[v]);
            case COLOR -> hex(v);
            case TOGGLE -> "";
        };
    }

    JsonElement save() { return kind == Kind.COLOR ? new JsonPrimitive(hex(v)) : kind == Kind.TOGGLE ? new JsonPrimitive(on()) : new JsonPrimitive(v); }

    void load(JsonElement e) {
        if (!(e instanceof JsonPrimitive p)) return;
        if (kind == Kind.TOGGLE) {
            if (p.isBoolean()) v = p.getAsBoolean() ? 1 : 0;
        } else if (kind == Kind.COLOR) {
            Integer c = p.isString() ? parse(p.getAsString()) : null;
            if (c != null) v = c;
            // starsze wersje zapisywały numer koloru z listy
            else if (p.isNumber() && p.getAsDouble() >= 1 && p.getAsDouble() < Look.COLORS.length) v = id.equals("back") ? Pen.mix(Look.COLORS[p.getAsInt()], 0xFF0A0D18, 0.5) : Look.COLORS[p.getAsInt()];
        } else if (p.isNumber() && Double.isFinite(p.getAsDouble())) set((int) Math.clamp(p.getAsDouble(), min, max));
    }

    static String hex(int color) { return "#%06X".formatted(color & 0xFFFFFF); }

    /** Przyjmuje #RRGGBB, RRGGBB i skrót #RGB; null, jeśli to nie kolor. */
    public static Integer parse(String s) {
        s = s.strip();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 3) s = "" + s.charAt(0) + s.charAt(0) + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2);
        if (s.length() != 6 || !s.chars().allMatch(c -> c < 128 && Character.digit(c, 16) >= 0)) return null;
        return 0xFF000000 | Integer.parseInt(s, 16);
    }
}
