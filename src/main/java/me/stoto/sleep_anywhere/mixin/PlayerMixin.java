package me.stoto.sleep_anywhere.mixin;

import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla recalculates the pose every tick and would turn a bed-less SLEEPING pose back into STANDING.
 * A player in SLEEPING pose who is not in a bed is a ground sleeper (the server sets and clears the pose),
 * so the recalculation is skipped. This runs on both sides, so remote clients keep the pose too.
 */
@Mixin(Player.class)
public abstract class PlayerMixin {
	@Inject(method = "updatePlayerPose", at = @At("HEAD"), cancellable = true)
	private void sleepAnywhere$keepGroundSleepPose(CallbackInfo ci) {
		Player self = (Player) (Object) this;
		if (self.getPose() == Pose.SLEEPING && !self.isSleeping()) {
			ci.cancel();
		}
	}
}
