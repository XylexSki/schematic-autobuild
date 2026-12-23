package dev.autobuild.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.autobuild.AutoBuild;
import dev.autobuild.Clicks;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;

/** While easy place turns a block another way than the camera looks, the game's own movement packet carries that view. */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
	@WrapMethod(method = "sendPosition")
	private void autobuild$sendView(Operation<Void> send) {
		Vec2 view = AutoBuild.builder().view();
		if (view == null) {
			send.call();
		} else {
			Clicks.withView((LocalPlayer) (Object) this, view, send::call);
		}
	}
}
