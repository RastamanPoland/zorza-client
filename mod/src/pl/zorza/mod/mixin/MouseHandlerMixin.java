package pl.zorza.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Binds;
import pl.zorza.mod.Freelook;
import pl.zorza.mod.Zoom;

@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void zorza$scroll(long window, double x, double y, CallbackInfo ci) {
        if (Zoom.scroll(y)) ci.cancel();
    }

    @ModifyExpressionValue(method = "turnPlayer", at = @At(value = "INVOKE", target = "Ljava/lang/Double;doubleValue()D"))
    private double zorza$slower(double sensitivity) {
        return Zoom.sensitivity(sensitivity);
    }

    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void zorza$look(LocalPlayer player, double dx, double dy, Operation<Void> original) {
        if (Freelook.active()) Freelook.turn(dx, dy);
        else original.call(player, dx, dy);
    }

    @Inject(method = "onButton", at = @At("HEAD"))
    private void zorza$bind(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
        if (action == 1) Binds.press(InputConstants.Type.MOUSE.getOrCreate(info.button()));
    }
}
