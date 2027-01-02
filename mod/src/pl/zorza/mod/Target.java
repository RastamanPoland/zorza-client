package pl.zorza.mod;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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

    /** Wiersz pod nazwą: ikony przedmiotów i napis, pełny oraz krótki; color 0 = zwykły. */
    record Row(List<ItemStack> items, String text, String brief, int color) {
        Row(List<ItemStack> items, String text, int color) { this(items, text, text, color); }
    }
    record Info(ItemStack icon, String title, float life, float max, List<Row> rows) {}

    private Info info;
    private long read;
    /** Słaba, żeby po wyjściu ze świata nie trzymać go w pamięci. */
    private WeakReference<Object> level = new WeakReference<>(null);
    /** Jedzenie danego gatunku; liczone raz, bo wymaga przejrzenia wszystkich przedmiotów. */
    private final Map<EntityType<?>, List<ItemStack>> foods = new HashMap<>();

    Target() {
        super("target", true, false, 0.5, 0.16,
            Opt.choice("lines", "Lines", "Liczba linijek", "One line uses short descriptions", "Przy małej liczbie linijek opisy są krótsze", 0, "As many as needed", "Ile potrzeba", "1", "1", "2", "2", "3", "3", "4", "4"),
            Opt.toggle("icon", "Picture", "Obrazek", "Picture of the block or creature", "Obrazek bloku albo stworzenia", true),
            Opt.toggle("blocks", "Blocks", "Bloki", "Shows the block you look at", "Pokazuje blok, na który patrzysz", true),
            Opt.toggle("least", "Block: weakest tool", "Blok: najsłabsze narzędzie", "The weakest tool that is enough", "Najsłabsze narzędzie, które wystarczy", true),
            Opt.toggle("best", "Block: fastest tool", "Blok: najszybsze narzędzie", "The tool that breaks it fastest", "Narzędzie, które rozbije go najszybciej", true),
            Opt.toggle("time", "Block: breaking time", "Blok: czas rozbijania", "With what you hold now, and whether anything drops", "Tym, co masz w ręce, i czy coś wypadnie", true),
            Opt.toggle("spawn", "Block: monsters", "Blok: potwory", "Whether monsters can appear on top of it", "Czy potwory mogą się na nim pojawić", true),
            Opt.toggle("mobs", "Creatures and players", "Stworzenia i gracze", "Shows who you look at", "Pokazuje, na kogo patrzysz", true),
            Opt.toggle("life", "Creature: health", "Stworzenie: zdrowie", "Hearts and a bar", "Serce, liczba i pasek", true),
            Opt.toggle("armor", "Creature: armor", "Stworzenie: zbroja", "Armor points", "Punkty zbroi", true),
            Opt.toggle("state", "Creature: details", "Stworzenie: szczegóły", "Species, whether it is a baby or needs taming", "Gatunek, czy to młode i czy trzeba je oswoić", true),
            Opt.toggle("food", "Creature: breeding food", "Stworzenie: jedzenie", "What to feed the animal so that it has young", "Czym nakarmić zwierzę, żeby miało młode", true),
            Opt.slider("far", "Creature distance", "Zasięg stworzeń", "From how far creatures are shown", "Z jak daleka pokazywać stworzenia", 4, 32, 2, 12, " m"));
    }

    String name() { return t("Looking at", "Patrzysz na"); }
    String about() { return t("Block with the best tool, or a creature with its health and food", "Blok i najlepsze narzędzie albo stworzenie, jego zdrowie i jedzenie"); }
    boolean uses(Opt o) {
        return switch (o.id) {
            case "least", "best", "time", "spawn" -> opt("blocks").on();
            case "life", "armor", "state", "food", "far" -> opt("mobs").on();
            default -> true;
        };
    }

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
        tools(mc, state, pos, rows);
        if (opt("spawn").on()) {
            int danger = LightGrid.danger(mc.level, pos.above());
            String title = t("Monsters: ", "Potwory: ");
            rows.add(new Row(List.of(), title + switch (danger) {
                case 2 -> t("at any time", "o każdej porze");
                case 1 -> t("only at night", "tylko w nocy");
                case 0 -> t("no, enough light", "nie, jest dość światła");
                default -> t("never here", "tu się nie pojawią");
            }, title.toLowerCase(Locale.ROOT) + switch (danger) {
                case 2 -> t("always", "zawsze");
                case 1 -> t("night", "w nocy");
                default -> t("no", "nie");
            }, danger == 2 ? BAD : danger == 1 ? 0xFFFACC15 : 0));
        }
        ItemStack icon = state.getCloneItemStack(mc.level, pos, false);
        return new Info(icon, state.getBlock().getName().getString(), 0, 0, rows);
    }

    private void tools(Minecraft mc, BlockState state, BlockPos pos, List<Row> rows) {
        if (state.getDestroySpeed(mc.level, pos) < 0) {
            rows.add(new Row(List.of(), t("Cannot be broken", "Nie da się rozbić"), BAD));
            return;
        }
        boolean wantLeast = opt("least").on(), wantBest = opt("best").on();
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
        if (wantLeast && !needs) rows.add(new Row(List.of(), t("Any tool or your hand will do", "Wystarczy ręka"), t("hand", "ręka"), 0));
        else if (wantLeast && !least.isEmpty()) rows.add(new Row(List.of(least), t("At least: ", "Co najmniej: ") + name(least), "min.", 0));
        if (wantBest && !best.isEmpty()) rows.add(new Row(List.of(best), t("Fastest: ", "Najszybciej: ") + name(best), t("best", "najl."), 0));
        if (!opt("time").on()) return;
        float part = state.getDestroyProgress(mc.player, mc.level, pos);
        boolean drops = !needs || mc.player.getMainHandItem().isCorrectToolForDrops(state);
        String time = part >= 1 ? t("at once", "od razu") : part <= 0 ? "—" : Health.number((float) Math.ceil(1 / part) / 20) + " s";
        rows.add(new Row(List.of(), t("Now: ", "Teraz: ") + time + (drops ? "" : t(", drops nothing", ", nic nie wypadnie")), time + (drops ? "" : t(", no drop", ", bez łupu")), drops ? GOOD : BAD));
    }

    private Info entity(Entity e) {
        List<Row> rows = new ArrayList<>();
        ItemStack icon = e.getPickResult();
        boolean state = opt("state").on();
        String title = e.getDisplayName().getString().replaceAll("§.", "");
        if (state && e.hasCustomName()) rows.add(new Row(List.of(), e.getType().getDescription().getString(), 0));
        if (!(e instanceof LivingEntity who)) return new Info(icon == null ? ItemStack.EMPTY : icon, title, 0, 0, rows);
        if (opt("armor").on() && who.getArmorValue() > 0) rows.add(new Row(List.of(), t("Armor: ", "Zbroja: ") + who.getArmorValue(), 0));
        if (state && e instanceof AgeableMob a && a.isBaby()) rows.add(new Row(List.of(), t("Baby", "Młode"), 0));
        if (opt("food").on()) {
            List<ItemStack> food = foods.computeIfAbsent(e.getType(), x -> food(e));
            if (!food.isEmpty()) {
                if (state && (e instanceof TamableAnimal a && !a.isTame() || e instanceof AbstractHorse h && !(e instanceof Camel) && !h.isTamed())) rows.add(new Row(List.of(), t("Tame it first", "Najpierw oswój"), 0xFFFACC15));
                rows.add(new Row(food.subList(0, Math.min(6, food.size())), t("Breeding", "Rozmnażanie") + (food.size() > 6 ? " +" + (food.size() - 6) : food.size() == 1 ? ": " + name(food.getFirst()) : ""), food.size() > 6 ? "+" + (food.size() - 6) : "", 0));
            }
        }
        return new Info(icon == null ? ItemStack.EMPTY : icon, title, Math.max(0, who.getHealth()) + who.getAbsorptionAmount(), opt("life").on() ? who.getMaxHealth() : 0, rows);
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

    // ------------------------------------------------------------ rysowanie

    /** Kawałek linijki: nazwa (row i life puste), zdrowie albo wiersz. */
    private record Part(Info info, boolean life, Row row, boolean brief) {
        private boolean title() { return !life && row == null; }
        private String text() { return title() ? info.title : life ? Health.number(info.life) + " / " + Health.number(info.max) : brief ? row.brief : row.text; }
        float width(Pen p) {
            if (title()) return p.width(info.title, 10, true);
            if (life) return p.width(text(), 8, true) + (brief ? 11 : 46) * p.u;
            float items = row.items.size() * 13 * p.u;
            return text().isEmpty() ? items : items + p.width(text(), 8, false) + (items > 0 ? 2 * p.u : 0);
        }
    }

    /** Dzieli treść na linijki. Gdy jest ich za dużo, łączy sąsiednie tak, żeby całość była jak najwęższa. */
    private List<List<Part>> lines(Pen p, Info i) {
        int limit = opt("lines").v, count = 1 + (i.max > 0 ? 1 : 0) + i.rows.size();
        boolean brief = limit > 0 && count > limit;
        List<Part> parts = new ArrayList<>();
        parts.add(new Part(i, false, null, brief));
        if (i.max > 0) parts.add(new Part(i, true, null, brief));
        for (Row r : i.rows) parts.add(new Part(i, false, r, brief));
        if (!brief) return parts.stream().map(List::of).toList();
        float room = 0;
        for (Part a : parts) room = Math.max(room, a.width(p));
        while (true) {
            List<List<Part>> out = new ArrayList<>();
            float used = 0, next = Float.MAX_VALUE;
            for (Part a : parts) {
                float w = a.width(p), with = used + GAP * p.u + w;
                if (!out.isEmpty() && with <= room) {
                    out.getLast().add(a);
                    used = with;
                } else {
                    if (!out.isEmpty()) next = Math.min(next, with);
                    out.add(new ArrayList<>(List.of(a)));
                    used = w;
                }
            }
            if (out.size() <= limit) return out;
            room = next; // najmniejsza szerokość, przy której coś się jeszcze zmieści
        }
    }
    private static final int GAP = 9;

    private static float wide(Pen p, List<Part> line) {
        float w = (line.size() - 1) * GAP * p.u;
        for (Part a : line) w += a.width(p);
        return w;
    }
    private static float high(List<Part> line) { return line.stream().anyMatch(Part::title) ? 15 : line.stream().anyMatch(a -> a.life || a.row != null && !a.row.items.isEmpty()) ? 14 : 11; }
    private boolean icon(Info i) { return opt("icon").on() && !i.icon.isEmpty(); }

    float width(Pen p) {
        Info i = info();
        if (i == null) return 0;
        float w = 0;
        List<List<Part>> lines = lines(p, i);
        for (List<Part> line : lines) w = Math.max(w, wide(p, line));
        return w + (icon(i) ? lines.size() == 1 ? 29 : 34 : 14) * p.u;
    }

    float height(Pen p) {
        Info i = info();
        if (i == null) return 0;
        List<List<Part>> lines = lines(p, i);
        if (lines.size() == 1) return 18 * p.u;
        float h = 7;
        for (List<Part> line : lines) h += high(line);
        return Math.max(h, icon(i) ? 24 : 0) * p.u;
    }

    void paint(Pen p, float x, float y) {
        Info i = info();
        if (i == null) return;
        List<List<Part>> lines = lines(p, i);
        boolean one = lines.size() == 1;
        float w = width(p), h = height(p), left = x + 7 * p.u, at = y + (one ? 1.5f : 3) * p.u, right = x + w - 7 * p.u;
        plate(p, x, y, w, h);
        if (icon(i)) {
            p.item(i.icon, left - (one ? 2 : 1) * p.u, y + (one ? 3 : 4) * p.u, p.u * (one ? 0.75f : 1));
            left += (one ? 15 : 20) * p.u;
        }
        for (List<Part> line : lines) {
            float tx = left, mid = at + high(line) * p.u / 2;
            for (Part a : line) {
                if (tx > left) p.round(tx - (GAP / 2f + 0.75f) * p.u, mid - 0.75f * p.u, 1.5f * p.u, 1.5f * p.u, p.u, soft());
                part(p, a, tx, mid, right);
                tx += a.width(p) + GAP * p.u;
            }
            at += high(line) * p.u;
        }
    }

    private void part(Pen p, Part a, float x, float mid, float right) {
        if (a.title()) p.text(a.text(), x, mid, 10, true, text());
        else if (a.life) {
            int s = Math.round(9 * p.u), top = Math.round(mid - s / 2f);
            p.g.blitSprite(GuiPipeline.TEXTURED, Health.EMPTY, Math.round(x), top, s, s);
            p.g.blitSprite(GuiPipeline.TEXTURED, Health.FULL, Math.round(x), top, s, s);
            p.text(a.text(), x + 11 * p.u, mid, 8, true, text());
            if (a.brief) return;
            float from = x + 16 * p.u + p.width(a.text(), 8, true), bar = right - from, part = Math.clamp(a.info.life / a.info.max, 0, 1);
            p.round(from, mid - 1.5f * p.u, bar, 3 * p.u, 1.5f * p.u, 0x40FFFFFF);
            if (part > 0) p.round(from, mid - 1.5f * p.u, Math.max(3 * p.u, bar * part), 3 * p.u, 1.5f * p.u, part > 0.5f ? GOOD : part > 0.25f ? 0xFFFACC15 : BAD);
        } else {
            for (ItemStack s : a.row.items) {
                p.item(s, x, mid - 6 * p.u, p.u * 0.75f);
                x += 13 * p.u;
            }
            p.text(a.text(), x + (a.row.items.isEmpty() ? 0 : 2 * p.u), mid, 8, false, a.row.color == 0 ? soft() : a.row.color);
        }
    }
}
