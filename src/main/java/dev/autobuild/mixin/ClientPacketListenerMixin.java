package dev.autobuild.mixin;

import dev.autobuild.AutoBuild;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.world.entity.Relative;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Answers of the server that the mod has to know about. */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
	@Inject(method = "handleMovePlayer", at = @At("TAIL"))
	private void autobuild$moved(ClientboundPlayerPositionPacket packet, CallbackInfo info) {
		AutoBuild.builder().corrected(!packet.relatives().containsAll(Relative.ROTATION));
	}

	@Inject(method = "handleRotatePlayer", at = @At("TAIL"))
	private void autobuild$turned(ClientboundPlayerRotationPacket packet, CallbackInfo info) {
		AutoBuild.builder().corrected(!packet.relativeY() || !packet.relativeX());
	}

	@Inject(method = "handleBlockChangedAck", at = @At("TAIL"))
	private void autobuild$answered(ClientboundBlockChangedAckPacket packet, CallbackInfo info) {
		AutoBuild.builder().answered(packet.sequence());
	}
}
