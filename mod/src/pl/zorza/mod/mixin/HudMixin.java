package pl.zorza.mod.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;
import pl.zorza.mod.ZorzaScreen;

@Mixin(Hud.class)
abstract class HudMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void zorza$draw(GuiGraphicsExtractor g, CallbackInfo ci) {
        Hud hud = (Hud) (Object) this;
        Minecraft mc = Minecraft.getInstance();
        // F1 chowa, a F3 ma własne napisy w tym samym miejscu; nasze menu rysuje dodatki samo
        if (hud.isHidden() || hud.getDebugOverlay().showDebugScreen() || mc.player == null || mc.gui.screen() instanceof ZorzaScreen) return;
        g.nextStratum();
        Addon.drawAll(g);
    }
}
