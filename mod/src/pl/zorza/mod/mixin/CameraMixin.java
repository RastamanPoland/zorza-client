package pl.zorza.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import pl.zorza.mod.Freelook;
import pl.zorza.mod.Zoom;

@Mixin(Camera.class)
abstract class CameraMixin {
    @ModifyReturnValue(method = "calculateFov", at = @At("TAIL"))
    private float zorza$zoom(float fov) {
        return Zoom.apply(fov);
    }

    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewYRot(F)F"))
    private float zorza$yaw(Entity entity, float part, Operation<Float> original) { return Freelook.active() ? Freelook.yaw() : original.call(entity, part); }

    @WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewXRot(F)F"))
    private float zorza$pitch(Entity entity, float part, Operation<Float> original) { return Freelook.active() ? Freelook.pitch() : original.call(entity, part); }
}
