package pl.zorza.mod.mixin;

import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import pl.zorza.mod.Addon;

@Mixin(KeyboardInput.class)
abstract class KeyboardInputMixin {
    /** Tak, jakby gracz trzymał klawisz sprintu; głód i przeszkody dalej sprawdza gra. */
    @ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Input;<init>(ZZZZZZZ)V"), index = 6)
    private boolean zorza$sprint(boolean sprint) {
        return sprint || Addon.SPRINT.on;
    }
}
