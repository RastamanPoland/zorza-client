package pl.zorza.mod.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.BossHealthOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;

@Mixin(BossHealthOverlay.class)
abstract class BossOverlayMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void zorza$hide(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (Addon.BOSS.on) ci.cancel();
    }
}
