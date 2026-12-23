package dev.autobuild.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.autobuild.AutoBuild;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.world.entity.Relative;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** When the server corrects the player's position or view, the game answers at once with the view of the camera. Easy place has to know. */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
	@WrapMethod(method = "handleMovePlayer")
	private void autobuild$corrected(ClientboundPlayerPositionPacket packet, Operation<Void> handle) {
		autobuild$answer(!packet.relatives().containsAll(Relative.ROTATION), () -> handle.call(packet));
	}

	@WrapMethod(method = "handleRotatePlayer")
	private void autobuild$turned(ClientboundPlayerRotationPacket packet, Operation<Void> handle) {
		autobuild$answer(!packet.relativeY() || !packet.relativeX(), () -> handle.call(packet));
	}

	@Unique
	private static void autobuild$answer(boolean turns, Runnable handle) {
		// The game first calls this on the network thread, only to hand it over.
		if (Minecraft.getInstance().isSameThread()) {
			AutoBuild.builder().corrected(turns, handle);
		} else {
			handle.run();
		}
	}
}
