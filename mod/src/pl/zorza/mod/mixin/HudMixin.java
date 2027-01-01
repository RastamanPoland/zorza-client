package pl.zorza.mod.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.Hud;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;
import pl.zorza.mod.Ways;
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
        Ways.drawAll(g);
        Addon.drawAll(g);
    }

    /** Nakładka z dyni; mróz i portal rysują się jak zwykle. */
    @WrapOperation(method = "extractCameraOverlays", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/client/gui/Hud;extractTextureOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/resources/Identifier;F)V"))
    private void zorza$pumpkin(Hud hud, GuiGraphicsExtractor g, Identifier texture, float alpha, Operation<Void> original) {
        if (!Addon.PUMPKIN.on) original.call(hud, g, texture, alpha);
    }

    /** Tylko sam celownik; wskaźnik siły ciosu pod nim rysuje dalej gra. */
    @WrapOperation(method = "extractCrosshair", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lnet/minecraft/client/gui/GuiPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void zorza$crosshair(GuiGraphicsExtractor g, GuiPipeline pipeline, Identifier sprite, int x, int y, int w, int h, Operation<Void> original) {
        if (Addon.CROSSHAIR.on) Addon.crosshair(g);
        else original.call(g, pipeline, sprite, x, y, w, h);
    }

    @Inject(method = "extractScoreboardSidebar", at = @At("HEAD"), cancellable = true)
    private void zorza$scores(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (Addon.SCORES.on) ci.cancel();
    }
}
