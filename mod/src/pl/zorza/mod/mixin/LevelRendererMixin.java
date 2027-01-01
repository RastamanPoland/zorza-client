package pl.zorza.mod.mixin;

import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import pl.zorza.mod.Addon;

/** Kolor i grubość ramki bloku, na który patrzy gracz. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    private static final String DRAW = "Lnet/minecraft/client/renderer/LevelRenderer;submitHitOutline(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/client/renderer/state/level/BlockOutlineRenderState;IFZ)V";

    @ModifyArg(method = "submitBlockOutline", at = @At(value = "INVOKE", ordinal = 1, target = DRAW), index = 4)
    private int zorza$color(int color) { return Addon.OUTLINE.on ? Addon.outlineColor() : color; }

    @ModifyArg(method = "submitBlockOutline", at = @At(value = "INVOKE", ordinal = 1, target = DRAW), index = 5)
    private float zorza$width(float width) { return Addon.OUTLINE.on ? width * Addon.OUTLINE.opt("size").v / 100f : width; }
}
