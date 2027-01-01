package pl.zorza.mod.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Addon;

@Mixin(ScreenEffectRenderer.class)
abstract class ScreenEffectMixin {
    @Inject(method = "submitFire", at = @At("HEAD"))
    private static void zorza$lower(PoseStack pose, SubmitNodeCollector out, TextureAtlasSprite sprite, CallbackInfo ci) {
        pose.pushPose();
        if (Addon.FIRE.on) pose.translate(0, -Addon.FIRE.opt("low").v / 100f, 0);
    }

    @Inject(method = "submitFire", at = @At("TAIL"))
    private static void zorza$back(PoseStack pose, SubmitNodeCollector out, TextureAtlasSprite sprite, CallbackInfo ci) { pose.popPose(); }
}
