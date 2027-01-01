package pl.zorza.mod.mixin;

import net.minecraft.client.renderer.debug.EntityHitboxDebugRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import pl.zorza.mod.Addon;

@Mixin(EntityHitboxDebugRenderer.class)
abstract class HitboxMixin {
    @ModifyArg(method = "showHitboxes", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/gizmos/GizmoStyle;stroke(I)Lnet/minecraft/gizmos/GizmoStyle;"), index = 0)
    private int zorza$color(int color) { return color == -1 ? Addon.HITBOX.opt("color").v : color; }
}
