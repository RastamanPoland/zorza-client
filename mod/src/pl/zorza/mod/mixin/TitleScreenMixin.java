package pl.zorza.mod.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Look;
import pl.zorza.mod.Title;
import pl.zorza.mod.ZorzaScreen;

@Mixin(TitleScreen.class)
abstract class TitleScreenMixin extends Screen {
    private TitleScreenMixin(Component title) { super(title); }

    @Inject(method = "init", at = @At("TAIL"))
    private void zorza$button(CallbackInfo ci) {
        if (Look.TITLE.on()) addRenderableWidget(Button.builder(Component.literal("Zorza"), b -> minecraft.gui.setScreen(new ZorzaScreen())).bounds(4, 4, 20, 20).build());
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void zorza$draw(GuiGraphicsExtractor g, CallbackInfo ci) {
        if (!Look.TITLE.on()) return;
        Title.draw(g, children());
        ci.cancel();
    }
}
