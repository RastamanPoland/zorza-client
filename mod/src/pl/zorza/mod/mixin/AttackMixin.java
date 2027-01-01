package pl.zorza.mod.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.zorza.mod.Hits;

@Mixin(MultiPlayerGameMode.class)
abstract class AttackMixin {
    @Inject(method = "attack", at = @At("HEAD"))
    private void zorza$count(Player player, Entity target, CallbackInfo ci) { Hits.attack(player, target); }
}
