package dev.autobuild.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.autobuild.AutoBuild;
import net.minecraft.client.Options;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Background: the pause menu would stop the build. Changing the option instead could save the change for good. */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@WrapOperation(method = "render", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;pauseOnLostFocus:Z"))
	private boolean autobuild$pauses(Options options, Operation<Boolean> pauses) {
		return pauses.call(options) && !AutoBuild.builder().runsInBackground();
	}
}
