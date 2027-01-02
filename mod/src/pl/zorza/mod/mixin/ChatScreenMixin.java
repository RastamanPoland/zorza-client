package pl.zorza.mod.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import pl.zorza.mod.ChatCopy;

@Mixin(ChatScreen.class)
abstract class ChatScreenMixin {
    /** Dopiero po tym, jak gra sprawdzi podpowiedzi komend i linki w wiadomościach. */
    @Inject(method = "mouseClicked", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"), cancellable = true)
    private void zorza$copy(MouseButtonEvent e, boolean twice, CallbackInfoReturnable<Boolean> cir) {
        if (ChatCopy.click(e)) cir.setReturnValue(true);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void zorza$hint(GuiGraphicsExtractor g, CallbackInfo ci) { ChatCopy.paint(g); }
}
