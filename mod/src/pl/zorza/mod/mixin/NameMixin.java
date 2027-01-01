package pl.zorza.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import pl.zorza.mod.Addon;

@Mixin(LivingEntityRenderer.class)
abstract class NameMixin {
    @ModifyReturnValue(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z", at = @At("RETURN"))
    private boolean zorza$own(boolean show, LivingEntity entity, double distance) {
        Minecraft mc = Minecraft.getInstance();
        return show || Addon.OWNNAME.on && entity == mc.player && mc.gui.screen() == null && !mc.options.getCameraType().isFirstPerson() && !mc.gui.hud.isHidden();
    }
}
