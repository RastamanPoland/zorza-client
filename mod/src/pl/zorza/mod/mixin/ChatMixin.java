package pl.zorza.mod.mixin;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import pl.zorza.mod.Addon;

@Mixin(ChatComponent.class)
abstract class ChatMixin {
    @ModifyVariable(method = "addMessage", at = @At("HEAD"), argsOnly = true)
    private Component zorza$time(Component message) {
        if (!Addon.CHATTIME.on) return message;
        return Component.empty().append(Component.literal(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) + " ").withStyle(ChatFormatting.GRAY)).append(message);
    }
}
