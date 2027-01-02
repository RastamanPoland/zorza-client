package pl.zorza.mod.mixin;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import pl.zorza.mod.Addon;
import pl.zorza.mod.ChatCopy;

@Mixin(ChatComponent.class)
abstract class ChatMixin implements ChatCopy.Chat {
    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private List<GuiMessage.Line> trimmedMessages;
    @Shadow private int chatScrollbarPos;
    @Shadow private double getScale() { throw new AssertionError(); }
    @Shadow private int getWidth() { throw new AssertionError(); }
    @Shadow private int getLineHeight() { throw new AssertionError(); }
    @Shadow public abstract int getLinesPerPage();

    /** Te same wymiary, z których gra rysuje czat: wiersze idą od dołu, 40 jednostek nad krawędzią okna. */
    @Override
    public ChatCopy.Spot zorza$at(double x, double y) {
        double scale = getScale();
        int line = getLineHeight(), bottom = (int) Math.floor((minecraft.getWindow().getGuiScaledHeight() - 40) / scale), count = Math.min(trimmedMessages.size() - chatScrollbarPos, getLinesPerPage());
        double wide = Math.ceil(getWidth() / scale) + 12;
        int row = (int) Math.floor((bottom - y / scale) / line);
        if (row < 0 || row >= count || x < 0 || x >= wide * scale) return null;
        GuiMessage message = trimmedMessages.get(row + chatScrollbarPos).parent();
        int low = row, high = row;
        while (low > 0 && trimmedMessages.get(low - 1 + chatScrollbarPos).parent() == message) low--;
        while (high < count - 1 && trimmedMessages.get(high + 1 + chatScrollbarPos).parent() == message) high++;
        return new ChatCopy.Spot(message.content(), 0, (float) ((bottom - (high + 1) * line) * scale), (float) (wide * scale), (float) ((high - low + 1) * line * scale));
    }

    @ModifyVariable(method = "addMessage", at = @At("HEAD"), argsOnly = true)
    private Component zorza$time(Component message) {
        if (!Addon.CHATTIME.on) return message;
        return Component.empty().append(Component.literal(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")) + " ").withStyle(ChatFormatting.GRAY)).append(message);
    }
}
