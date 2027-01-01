package pl.zorza.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import pl.zorza.mod.Daytime;

/** Własna pora dnia, widoczna tylko u gracza. */
@Mixin(targets = "net.minecraft.client.ClientClockManager$ClientClockInstance")
abstract class ClockMixin {
    @ModifyReturnValue(method = "totalTicks", at = @At("RETURN"))
    private long zorza$time(long ticks) { return Daytime.change(ticks); }
}
