package pl.zorza.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import pl.zorza.mod.Zoom;

@Mixin(Camera.class)
abstract class CameraMixin {
    @ModifyReturnValue(method = "calculateFov", at = @At("TAIL"))
    private float zorza$zoom(float fov) {
        return Zoom.apply(fov);
    }
}
