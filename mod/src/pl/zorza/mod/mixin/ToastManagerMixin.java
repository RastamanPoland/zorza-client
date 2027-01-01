package pl.zorza.mod.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;

/** Okienka dalej żyją swoim życiem i znikają po czasie, tylko ich nie widać. */
@Mixin(ToastManager.class)
abstract class ToastManagerMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void zorza$hide(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (Addon.TOASTS.on) ci.cancel();
    }
}
