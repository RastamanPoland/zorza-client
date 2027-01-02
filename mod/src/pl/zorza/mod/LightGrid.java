package pl.zorza.mod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.phys.Vec3;

/** Kolorowa siatka na blokach: ile jest światła i gdzie mogą pojawiać się potwory. */
public final class LightGrid {
    /** danger: 0 = bezpiecznie, 1 = potwory tylko w nocy, 2 = potwory o każdej porze. */
    public record Cell(double x, double y, double z, int light, int danger) {}
    public static List<Cell> cells = List.of();
    private static Object level;
    private static int ticks;

    /** Czy na tym miejscu może stanąć potwór: -1 = zły blok albo biom, dalej jak w Cell. Blok ocenia ta sama funkcja, której używa gra. */
    static int danger(Level level, BlockPos at) {
        if (!SpawnPlacementTypes.ON_GROUND.isSpawnPositionOk(level, at, EntityTypes.ZOMBIE)
            || !level.noCollision(EntityTypes.ZOMBIE.getSpawnAABB(at.getX() + 0.5, at.getY(), at.getZ() + 0.5))) return -1; // półpłyta albo dywan: potwór się nie mieści
        var biome = level.getBiome(at);
        if (biome.is(Biomes.MUSHROOM_FIELDS) || biome.is(Biomes.DEEP_DARK)) return -1;
        int limit = Math.min(7, level.dimensionType().monsterSpawnBlockLightLimit()); // w Netherze granicę wyznacza druga zasada gry, zawsze 7
        if (level.getBrightness(LightLayer.BLOCK, at) > limit) return 0;
        return level.dimensionType().hasSkyLight() && level.getBrightness(LightLayer.SKY, at) > 7 ? 1 : 2;
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!Addon.LIGHTGRID.on || mc.player == null || mc.level == null) {
            cells = List.of();
            level = null;
            return;
        }
        if (level == mc.level && ticks++ % 8 != 0) return;
        level = mc.level;
        int far = Addon.LIGHTGRID.opt("far").v;
        boolean all = !Addon.LIGHTGRID.opt("danger").on();
        List<Cell> out = new ArrayList<>();
        BlockPos me = mc.player.blockPosition();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int dx = -far; dx <= far; dx++)
            for (int dz = -far; dz <= far; dz++) {
                if (dx * dx + dz * dz > far * far) continue;
                for (int dy = -6; dy <= 4; dy++) {
                    at.set(me.getX() + dx, me.getY() + dy, me.getZ() + dz);
                    int danger = danger(mc.level, at);
                    if (danger < 0 || danger == 0 && !all) continue;
                    int light = mc.level.getBrightness(LightLayer.BLOCK, at);
                    var state = mc.level.getBlockState(at);
                    double up = state.getBlock() instanceof SnowLayerBlock ? state.getValue(SnowLayerBlock.LAYERS) / 8.0 : Math.max(0, state.getCollisionShape(mc.level, at).max(Direction.Axis.Y));
                    out.add(new Cell(at.getX(), at.getY() + (Double.isFinite(up) ? up : 0) + 0.015, at.getZ(), light, danger));
                }
            }
        cells = out;
    }

    /** Wołane, gdy gra zbiera rzeczy do narysowania w świecie; bloki zasłaniają siatkę jak zwykłe przedmioty. */
    public static void draw() {
        if (!Addon.LIGHTGRID.on || cells.isEmpty()) return;
        int style = Addon.LIGHTGRID.opt("style").v;
        double full = 1 - Addon.LIGHTGRID.opt("clear").v / 100.0;
        int[] colors = {Addon.LIGHTGRID.opt("safe").v, Addon.LIGHTGRID.opt("night").v, Addon.LIGHTGRID.opt("always").v};
        GizmoStyle[] styles = new GizmoStyle[3];
        TextGizmo.Style[] texts = new TextGizmo.Style[3];
        for (int i = 0; i < 3; i++) {
            styles[i] = GizmoStyle.strokeAndFill(Pen.alpha(colors[i], full), 1.5f, Pen.alpha(colors[i], full * 0.4));
            texts[i] = TextGizmo.Style.forColorAndCentered(colors[i]).withScale(0.35f);
        }
        Vec3 eye = Minecraft.getInstance().gameRenderer.mainCamera().position();
        for (Cell c : cells) {
            if (style != 1) Gizmos.rect(new Vec3(c.x + 0.06, c.y, c.z + 0.06), new Vec3(c.x + 0.94, c.y, c.z + 0.94), Direction.UP, styles[c.danger]);
            if (style == 0) continue;
            Vec3 at = new Vec3(c.x + 0.5, c.y + 0.22, c.z + 0.5);
            if (at.distanceToSqr(eye) < 12 * 12) Gizmos.billboardText("" + c.light, at, texts[c.danger]);
        }
    }
}
