package pl.zorza.mod.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;

@Mixin(PlayerTabOverlay.class)
abstract class TabMixin {
    @Inject(method = "extractPingIcon", at = @At("HEAD"), cancellable = true)
    private void zorza$ping(GuiGraphicsExtractor g, int width, int x, int y, PlayerInfo info, CallbackInfo ci) {
        if (!Addon.TABPING.on) return;
        Addon.tabPing(g, x + width - 1, y + 4, info.getLatency());
        ci.cancel();
    }
}
