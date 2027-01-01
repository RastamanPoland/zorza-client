package pl.zorza.mod.mixin;

import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;

@Mixin(LightmapRenderStateExtractor.class)
abstract class LightmapMixin {
    /** Jasność jak po miksturze widzenia w ciemności, tylko bez efektu na graczu. */
    @Inject(method = "extract", at = @At("TAIL"))
    private void zorza$bright(LightmapRenderState state, float part, CallbackInfo ci) {
        if (Addon.BRIGHT.on) state.nightVisionEffectIntensity = Math.max(state.nightVisionEffectIntensity, Addon.BRIGHT.opt("power").v / 100f);
    }
}
