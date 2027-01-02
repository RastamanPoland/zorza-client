package pl.zorza.mod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Serduszka nad graczami i stworzeniami oraz liczby zadanych obrażeń. Pokazuje tylko to, co serwer przysyła każdemu graczowi. */
public final class Health {
    private static final double FAR = 64;
    private static final Identifier EMPTY = heart("container"), FULL = heart("full"), HALF = heart("half"), GOLD = heart("absorbing_full"), GOLD_HALF = heart("absorbing_half");

    /** Liczba, która wyskakuje przy trafionym stworzeniu. */
    public record Pop(Vec3 at, float amount, boolean heal, long since, float side) {}
    public static final List<Pop> POPS = new ArrayList<>();
    /** Zdrowie z poprzedniego ticku, według numeru stworzenia. */
    private static Map<Integer, Float> before = new HashMap<>();
    /** Stworzenia trafione przez gracza i tick, w którym to było. */
    private static final Map<Integer, Integer> MINE = new HashMap<>();
    /** Stworzenia, które gracz naprawdę widzi; przez ściany serduszek nie ma. */
    private static List<LivingEntity> seen = List.of();
    private static Object level;
    private static int ticks;

    private static Identifier heart(String name) { return Identifier.withDefaultNamespace("hud/heart/" + name); }

    private static float life(LivingEntity e) { return Math.max(0, e.getHealth()) + e.getAbsorptionAmount(); }

    /** Trafienie zgłoszone przez serwer; liczy się też strzała albo trójząb gracza. */
    public static void hurt(LivingEntity who, DamageSource source) {
        if (!Addon.DAMAGE.on || !who.level().isClientSide()) return;
        if (source.getEntity() != null && source.getEntity() == Minecraft.getInstance().player) MINE.put(who.getId(), ticks);
        else MINE.remove(who.getId());
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        boolean hearts = Addon.HEARTS.on, damage = Addon.DAMAGE.on;
        if (mc.level != level || mc.player == null || !hearts && !damage) {
            level = mc.level;
            before = new HashMap<>();
            seen = List.of();
            POPS.clear();
            MINE.clear();
            if (mc.player == null || !hearts && !damage) return;
        }
        Map<Integer, Float> now = new HashMap<>();
        List<LivingEntity> visible = new ArrayList<>();
        boolean look = ticks++ % 3 == 0;
        MINE.values().removeIf(t -> ticks - t > 20);
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof LivingEntity who) || e == mc.player || e instanceof ArmorStand || mc.player.distanceToSqr(e) > FAR * FAR) continue;
            float life = life(who);
            now.put(e.getId(), life);
            Float was = before.get(e.getId());
            if (damage && was != null && Math.abs(was - life) >= 0.05f) changed(mc.player, who, was - life);
            if (hearts && (look ? wanted(mc.player, who) : seen.contains(who) && !who.isRemoved())) visible.add(who);
        }
        before = now;
        seen = visible;
        long time = System.nanoTime();
        POPS.removeIf(a -> time - a.since > 1_200_000_000L);
    }

    private static void changed(Player me, LivingEntity who, float lost) {
        if (lost < 0 && !Addon.DAMAGE.opt("heal").on() || who.isInvisibleTo(me)) return;
        boolean mine = MINE.containsKey(who.getId());
        if (!mine && (lost < 0 ? !me.hasLineOfSight(who) : Addon.DAMAGE.opt("who").v == 0 || !me.hasLineOfSight(who))) return;
        if (POPS.size() >= 64) POPS.removeFirst();
        POPS.add(new Pop(who.position().add(0, who.getBbHeight() * 0.75, 0), Math.abs(lost), lost < 0, System.nanoTime(), (float) Math.random() * 2 - 1));
    }

    private static boolean wanted(Player me, LivingEntity e) {
        int who = Addon.HEARTS.opt("who").v;
        double far = Addon.HEARTS.opt("far").v;
        return (who == 0 || who == 1 == e instanceof Player) && e.isAlive() && me.distanceToSqr(e) < far * far && !e.isInvisibleTo(me) && !e.isSpectator()
            && !(Addon.HEARTS.opt("hurt").on() && life(e) >= e.getMaxHealth()) && me.hasLineOfSight(e);
    }

    static String number(float v) {
        float r = Math.round(v * 10) / 10f;
        return r == Math.rint(r) ? "" + (int) r : ("" + r).replace('.', Zorza.t(".", ",").charAt(0));
    }

    public static void drawAll(GuiGraphicsExtractor g) {
        if (seen.isEmpty() && POPS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        try (Pen p = new Pen(g)) {
            if (Addon.HEARTS.on) {
                float part = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
                Vec3 eye = mc.gameRenderer.mainCamera().position();
                seen.stream().filter(e -> !e.isRemoved()).sorted(Comparator.comparingDouble(e -> -e.position().distanceToSqr(eye))).forEach(e -> {
                    boolean named = e instanceof Player ? !e.isDiscrete() : e.hasCustomName();
                    Vec3 at = e.getPosition(part).add(0, e.getBbHeight() + (named ? 0.85 : 0.4), 0);
                    float[] s = Ways.project(p, at);
                    if (s != null) hearts(p, e, s[0], s[1], near(at, eye) * Addon.HEARTS.opt("size").v / 100f);
                });
            }
            if (!Addon.DAMAGE.on) return;
            long now = System.nanoTime();
            for (Iterator<Pop> i = POPS.iterator(); i.hasNext(); ) {
                Pop a = i.next();
                float age = (now - a.since) / 1.2e9f;
                float[] s = age >= 1 ? null : Ways.project(p, a.at);
                if (s == null) continue;
                p.u = p.gui * Addon.DAMAGE.opt("size").v / 100f;
                // wyskakuje, zwalnia i gaśnie
                float up = 1 - (1 - age) * (1 - age), x = s[0] + a.side * (8 + 10 * up) * p.u, y = s[1] - 26 * up * p.u;
                double light = Math.min(1, (1 - age) / 0.35);
                String text = (a.heal ? "+" : "-") + number(Addon.DAMAGE.opt("unit").v == 1 ? a.amount / 2 : a.amount) + (Addon.DAMAGE.opt("unit").v == 1 ? " ♥" : "");
                int color = a.heal ? 0xFF4ADE80 : Addon.DAMAGE.opt("color").v;
                float size = age < 0.08f ? 11 + 5 * (1 - age / 0.08f) : 11, off = Math.max(1, p.u * 0.8f);
                p.center(text, x + off, y + off, size, true, Pen.alpha(0xFF000000, light * 0.75));
                p.center(text, x, y, size, true, Pen.alpha(color, light));
            }
        }
    }

    /** Z bliska pełna wielkość, dalej coraz mniejsze, ale wciąż czytelne. */
    private static float near(Vec3 at, Vec3 eye) { return (float) Math.clamp(9 / at.distanceTo(eye), 0.45, 1.1); }

    private static void hearts(Pen p, LivingEntity e, float x, float y, float scale) {
        p.u = p.gui * scale;
        float life = Math.max(0, e.getHealth()), max = Math.max(e.getMaxHealth(), life), extra = e.getAbsorptionAmount();
        int style = Addon.HEARTS.opt("style").v, s = Math.max(5, Math.round(9 * p.u)), step = Math.max(4, Math.round(8 * p.u));
        if (style == 2) {
            float w = 44 * p.u, h = 5 * p.u, left = Math.clamp(life / max, 0, 1);
            p.round(x - w / 2 - p.u, y - h - p.u, w + 2 * p.u, h + 2 * p.u, h / 2 + p.u, 0xB00A0D18);
            if (left > 0) p.round(x - w / 2, y - h, Math.max(h, w * left), h, h / 2, left > 0.5 ? Pen.mix(0xFFFACC15, 0xFF4ADE80, left * 2 - 1) : Pen.mix(0xFFEF4444, 0xFFFACC15, left * 2));
            return;
        }
        int whole = (int) Math.ceil(max / 2), gold = (int) Math.ceil(extra / 2);
        if (style == 1 || whole + gold > 20) { // smok albo boss z serwera miałby setki serc
            String text = number(life + extra) + " / " + number(max);
            float w = p.width(text, 8, true) + s + 9 * p.u, left = x - w / 2;
            p.round(left, y - 12 * p.u, w, 12 * p.u, 4 * p.u, 0x990A0D18);
            int hx = Math.round(left + 3 * p.u), hy = Math.round(y - 6 * p.u - s / 2f);
            p.g.blitSprite(GuiPipeline.TEXTURED, EMPTY, hx, hy, s, s);
            p.g.blitSprite(GuiPipeline.TEXTURED, extra > 0 ? GOLD : FULL, hx, hy, s, s);
            p.text(text, left + s + 6 * p.u, y - 6 * p.u, 8, true, Look.TEXT);
            return;
        }
        int all = whole + gold, points = (int) Math.ceil(life), more = (int) Math.ceil(extra);
        for (int i = 0; i < all; i++) {
            int row = i / 10, in = Math.min(10, all - row * 10);
            int hx = Math.round(x - ((in - 1) * step + s) / 2f) + i % 10 * step, hy = Math.round(y - s) - row * (s + 1);
            p.g.blitSprite(GuiPipeline.TEXTURED, EMPTY, hx, hy, s, s);
            int have = i < whole ? points - i * 2 : more - (i - whole) * 2;
            if (have > 0) p.g.blitSprite(GuiPipeline.TEXTURED, i < whole ? have > 1 ? FULL : HALF : have > 1 ? GOLD : GOLD_HALF, hx, hy, s, s);
        }
    }
}
