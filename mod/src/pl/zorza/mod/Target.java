package pl.zorza.mod;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.equine.Donkey;
import net.minecraft.world.entity.animal.equine.Horse;
import net.minecraft.world.entity.animal.equine.Llama;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static pl.zorza.mod.Zorza.t;

/** Podgląd bloku albo stworzenia, na które patrzy gracz. */
final class Target extends Addon {
    static final int GOOD = 0xFF4ADE80, BAD = 0xFFFB7185;
    /** Narzędzia od najsłabszych; kolumny to rodzaje. */
    private static final Item[][] TOOLS = {
        {Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.COPPER_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE},
        {Items.WOODEN_AXE, Items.STONE_AXE, Items.COPPER_AXE, Items.IRON_AXE, Items.DIAMOND_AXE, Items.NETHERITE_AXE},
        {Items.WOODEN_SHOVEL, Items.STONE_SHOVEL, Items.COPPER_SHOVEL, Items.IRON_SHOVEL, Items.DIAMOND_SHOVEL, Items.NETHERITE_SHOVEL},
        {Items.WOODEN_HOE, Items.STONE_HOE, Items.COPPER_HOE, Items.IRON_HOE, Items.DIAMOND_HOE, Items.NETHERITE_HOE},
        {Items.SHEARS},
        {Items.WOODEN_SWORD, Items.STONE_SWORD, Items.COPPER_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD}};

    /** Wiersz pod nazwą: ikony przedmiotów i napis; color 0 = zwykły. */
    record Row(List<ItemStack> items, String text, int color) {}
    record Info(ItemStack icon, String title, float life, float max, List<Row> rows) {}

    private Info info;
    private long read;
    /** Słaba, żeby po wyjściu ze świata nie trzymać go w pamięci. */
    private WeakReference<Object> level = new WeakReference<>(null);
    /** Jedzenie danego gatunku; liczone raz, bo wymaga przejrzenia wszystkich przedmiotów. */
    private final Map<EntityType<?>, List<ItemStack>> foods = new HashMap<>();

    Target() {
        super("target", true, false, 0.5, 0.16,
            Opt.toggle("blocks", "Blocks", "Bloki", "Shows the block you look at", "Pokazuje blok, na który patrzysz", true),
            Opt.toggle("tool", "Best tool", "Najlepsze narzędzie", "What you need to break the block and how long it takes", "Czym rozbić blok i ile to potrwa", true),
            Opt.toggle("spawn", "Monsters on the block", "Potwory na bloku", "Whether monsters can appear on top of it", "Czy potwory mogą się na nim pojawić", true),
            Opt.toggle("mobs", "Creatures and players", "Stworzenia i gracze", "Shows name and health", "Pokazuje nazwę i zdrowie", true),
            Opt.toggle("food", "Breeding food", "Jedzenie do rozmnażania", "What to feed the animal so that it has young", "Czym nakarmić zwierzę, żeby miało młode", true),
            Opt.slider("far", "Creature distance", "Zasięg stworzeń", "From how far creatures are shown", "Z jak daleka pokazywać stworzenia", 4, 32, 2, 12, " m"));
    }

    String name() { return t("Looking at", "Patrzysz na"); }
    String about() { return t("Block with the best tool, or a creature with its health and food", "Blok i najlepsze narzędzie albo stworzenie, jego zdrowie i jedzenie"); }
    boolean uses(Opt o) { return o.id.equals("tool") || o.id.equals("spawn") ? opt("blocks").on() : !(o.id.equals("food") || o.id.equals("far")) || opt("mobs").on(); }

    Info info() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != level.get()) {
            level = new WeakReference<>(mc.level);
            foods.clear();
            read = 0;
        }
        long now = System.nanoTime();
        if (read == 0 || now - read > 70_000_000L) {
            read = now;
            info = mc.player == null || mc.level == null ? null : look(mc);
        }
        if (info != null || !sample) return info;
        // przykład przy układaniu; przed wejściem do świata gra nie zna jeszcze przedmiotów
        boolean items = mc.level != null;
        return new Info(items ? new ItemStack(Items.STONE) : ItemStack.EMPTY, items ? name(new ItemStack(Items.STONE)) : t("Stone", "Kamień"), 0, 0,
            List.of(new Row(items ? List.of(new ItemStack(Items.NETHERITE_PICKAXE)) : List.of(), t("Best: pickaxe", "Najlepszy: kilof"), 0)));
    }

    private Info look(Minecraft mc) {
        Player me = mc.player;
        if (opt("mobs").on()) {
            Vec3 eye = me.getEyePosition(), way = me.getViewVector(1);
            double far = opt("far").v;
            HitResult wall = me.pick(far, 1, false);
            if (wall.getType() != HitResult.Type.MISS) far = wall.getLocation().distanceTo(eye);
            EntityHitResult hit = ProjectileUtil.getEntityHitResult(me, eye, eye.add(way.scale(far)), me.getBoundingBox().expandTowards(way.scale(far)).inflate(1),
                e -> e.isPickable() && !e.isSpectator() && !e.isInvisibleTo(me), far * far);
            if (hit != null) return entity(hit.getEntity());
        }
        return opt("blocks").on() && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? block(mc, hit.getBlockPos()) : null;
    }

    private static String name(ItemStack s) { return s.getHoverName().getString(); }

    private Info block(Minecraft mc, BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir()) return null;
        List<Row> rows = new ArrayList<>();
        if (opt("tool").on()) tools(mc, state, pos, rows);
        if (opt("spawn").on()) {
            int danger = LightGrid.danger(mc.level, pos.above());
            rows.add(new Row(List.of(), t("Monsters: ", "Potwory: ") + switch (danger) {
                case 2 -> t("at any time", "o każdej porze");
                case 1 -> t("only at night", "tylko w nocy");
                case 0 -> t("no, enough light", "nie, jest dość światła");
                default -> t("never here", "tu się nie pojawią");
            }, danger == 2 ? BAD : danger == 1 ? 0xFFFACC15 : 0));
        }
        ItemStack icon = state.getCloneItemStack(mc.level, pos, false);
        return new Info(icon, state.getBlock().getName().getString(), 0, 0, rows);
    }

    private static void tools(Minecraft mc, BlockState state, BlockPos pos, List<Row> rows) {
        if (state.getDestroySpeed(mc.level, pos) < 0) {
            rows.add(new Row(List.of(), t("Cannot be broken", "Nie da się rozbić"), BAD));
            return;
        }
        boolean needs = state.requiresCorrectToolForDrops();
        ItemStack best = ItemStack.EMPTY, least = ItemStack.EMPTY;
        float speed = 1;
        for (Item[] kind : TOOLS) {
            ItemStack top = new ItemStack(kind[kind.length - 1]);
            float s = top.getDestroySpeed(state);
            if (s <= speed || needs && !top.isCorrectToolForDrops(state)) continue;
            speed = s;
            best = top;
            least = ItemStack.EMPTY;
            for (Item i : kind) {
                ItemStack tool = new ItemStack(i);
                if (tool.isCorrectToolForDrops(state)) {
                    least = tool;
                    break;
                }
            }
        }
        if (!needs) rows.add(new Row(List.of(), t("Any tool or your hand will do", "Wystarczy ręka"), 0));
        else if (!least.isEmpty()) rows.add(new Row(List.of(least), t("At least: ", "Co najmniej: ") + name(least), 0));
        if (!best.isEmpty()) rows.add(new Row(List.of(best), t("Fastest: ", "Najszybciej: ") + name(best), 0));
        float part = state.getDestroyProgress(mc.player, mc.level, pos);
        boolean drops = !needs || mc.player.getMainHandItem().isCorrectToolForDrops(state);
        String time = part >= 1 ? t("at once", "od razu") : part <= 0 ? "—" : Health.number((float) Math.ceil(1 / part) / 20) + " s";
        rows.add(new Row(List.of(), t("Now: ", "Teraz: ") + time + (drops ? "" : t(", drops nothing", ", nic nie wypadnie")), drops ? GOOD : BAD));
    }

    private Info entity(Entity e) {
        List<Row> rows = new ArrayList<>();
        ItemStack icon = e.getPickResult();
        String title = e.getDisplayName().getString().replaceAll("§.", "");
        if (e.hasCustomName()) rows.add(new Row(List.of(), e.getType().getDescription().getString(), 0));
        if (!(e instanceof LivingEntity who)) return new Info(icon == null ? ItemStack.EMPTY : icon, title, 0, 0, rows);
        if (who.getArmorValue() > 0) rows.add(new Row(List.of(), t("Armor: ", "Zbroja: ") + who.getArmorValue(), 0));
        if (e instanceof AgeableMob a && a.isBaby()) rows.add(new Row(List.of(), t("Baby", "Młode"), 0));
        if (opt("food").on()) {
            List<ItemStack> food = foods.computeIfAbsent(e.getType(), x -> food(e));
            if (!food.isEmpty()) {
                if (e instanceof TamableAnimal a && !a.isTame() || e instanceof AbstractHorse h && !(e instanceof Camel) && !h.isTamed()) rows.add(new Row(List.of(), t("Tame it first", "Najpierw oswój"), 0xFFFACC15));
                rows.add(new Row(food.subList(0, Math.min(6, food.size())), t("Breeding", "Rozmnażanie") + (food.size() > 6 ? " +" + (food.size() - 6) : food.size() == 1 ? ": " + name(food.getFirst()) : ""), 0));
            }
        }
        return new Info(icon == null ? ItemStack.EMPTY : icon, title, Math.max(0, who.getHealth()) + who.getAbsorptionAmount(), who.getMaxHealth(), rows);
    }

    /** Czym karmić, żeby były młode. Konie i osadnicy jedzą więcej rzeczy, niż potrzeba do rozmnażania. */
    private static List<ItemStack> food(Entity e) {
        List<Item> only = e instanceof Villager ? List.of(Items.BREAD, Items.CARROT, Items.POTATO, Items.BEETROOT)
            : e instanceof Llama ? List.of(Items.HAY_BLOCK)
            : e instanceof Horse || e instanceof Donkey ? List.of(Items.GOLDEN_CARROT, Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE) : null;
        if (only != null) return only.stream().map(ItemStack::new).toList();
        if (!(e instanceof Animal a) || e instanceof HappyGhast || e instanceof AbstractHorse && !(e instanceof Camel)) return List.of();
        List<ItemStack> out = new ArrayList<>();
        for (Item i : BuiltInRegistries.ITEM) {
            ItemStack s = new ItemStack(i);
            if (!s.isEmpty() && a.isFood(s)) out.add(s);
        }
        return out;
    }

    private static float wide(Pen p, Row r) { return p.width(r.text, 8, false) + (r.items.isEmpty() ? 0 : (r.items.size() * 13 + 2) * p.u); }

    float width(Pen p) {
        Info i = info();
        if (i == null) return 0;
        float w = p.width(i.title, 10, true);
        if (i.max > 0) w = Math.max(w, 82 * p.u);
        for (Row r : i.rows) w = Math.max(w, wide(p, r));
        return w + (i.icon.isEmpty() ? 14 : 34) * p.u;
    }

    float height(Pen p) {
        Info i = info();
        if (i == null) return 0;
        float h = 20 + (i.max > 0 ? 13 : 0);
        for (Row r : i.rows) h += r.items.isEmpty() ? 11 : 14;
        return Math.max(h + (h > 20 ? 3 : 0), i.icon.isEmpty() ? 0 : 24) * p.u;
    }

    void paint(Pen p, float x, float y) {
        Info i = info();
        if (i == null) return;
        float w = width(p), h = height(p);
        plate(p, x, y, w, h);
        float left = x + 7 * p.u;
        if (!i.icon.isEmpty()) {
            p.item(i.icon, left - p.u, y + 4 * p.u, p.u);
            left += 20 * p.u;
        }
        float at = y + 10.5f * p.u;
        if (i.max <= 0 && i.rows.isEmpty()) at = y + h / 2;
        p.text(i.title, left, at, 10, true, text());
        at = y + 20 * p.u;
        if (i.max > 0) {
            int s = Math.round(9 * p.u), top = Math.round(at + p.u);
            p.g.blitSprite(GuiPipeline.TEXTURED, Health.EMPTY, Math.round(left), top, s, s);
            p.g.blitSprite(GuiPipeline.TEXTURED, Health.FULL, Math.round(left), top, s, s);
            String hp = Health.number(i.life) + " / " + Health.number(i.max);
            float from = left + 12 * p.u, tw = p.width(hp, 8, true), bar = x + w - 7 * p.u - from - tw - 4 * p.u, part = Math.clamp(i.life / i.max, 0, 1);
            p.text(hp, from, at + 5.5f * p.u, 8, true, text());
            from += tw + 4 * p.u;
            if (bar > 10 * p.u) {
                p.round(from, at + 4 * p.u, bar, 3 * p.u, 1.5f * p.u, 0x40FFFFFF);
                if (part > 0) p.round(from, at + 4 * p.u, Math.max(3 * p.u, bar * part), 3 * p.u, 1.5f * p.u, part > 0.5f ? GOOD : part > 0.25f ? 0xFFFACC15 : BAD);
            }
            at += 13 * p.u;
        }
        for (Row r : i.rows) {
            float high = (r.items.isEmpty() ? 11 : 14) * p.u, tx = left;
            for (ItemStack s : r.items) {
                p.item(s, tx, at + p.u, p.u * 0.75f);
                tx += 13 * p.u;
            }
            p.text(r.text, tx + (r.items.isEmpty() ? 0 : 2 * p.u), at + high / 2, 8, false, r.color == 0 ? soft() : r.color);
            at += high;
        }
    }
}
