package pl.zorza.mod.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Health;

@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    /** Serwer mówi, kto kogo uderzył; zaraz potem przychodzi nowe zdrowie. */
    @Inject(method = "handleDamageEvent", at = @At("HEAD"))
    private void zorza$hurt(DamageSource source, CallbackInfo ci) { Health.hurt((LivingEntity) (Object) this, source); }
}
