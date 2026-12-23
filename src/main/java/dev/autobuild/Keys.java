package dev.autobuild;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import org.lwjgl.glfw.GLFW;

/** Presses the player's own movement keys, and tells them apart from keys the player really holds. */
final class Keys {
	private final Options options = Minecraft.getInstance().options;
	private boolean pressed;

	void walk(boolean forward, boolean jump, boolean sneak) {
		walk(forward, jump, sneak, false);
	}

	void walk(boolean forward, boolean jump, boolean sneak, boolean sprint) {
		set(options.keyUp, forward);
		set(options.keyJump, jump);
		set(options.keySprint, sprint);
		sneak(sneak);
	}

	/** Stops the player, who may walk in any direction. */
	void stand(boolean sneak) {
		walk(false, false, sneak);
		for (KeyMapping key : List.of(options.keyDown, options.keyLeft, options.keyRight)) {
			set(key, false);
		}
	}

	/** Leaves the walking keys to the player. */
	void sneak(boolean sneak) {
		set(options.keyShift, sneak);
		pressed = true;
	}

	/** Holds the food up to eat. */
	void use(boolean use) {
		set(options.keyUse, use);
		pressed = true;
	}

	/** Gives the keys back to the player. */
	void release() {
		if (pressed) {
			pressed = false;
			for (KeyMapping key : List.of(options.keyUp, options.keyDown, options.keyLeft, options.keyRight, options.keyJump, options.keySprint, options.keyShift, options.keyUse)) {
				set(key, Minecraft.getInstance().screen == null && isHeld(key));
			}
		}
	}

	private static void set(KeyMapping key, boolean down) {
		if (key.isDown() != down) {
			key.setDown(down);
		}
		// With "Sneak: Toggle", only another press lets go.
		if (key.isDown() != down) {
			key.setDown(true);
		}
	}

	/** The player is doing something. In Printer mode walking is fine. */
	boolean playerIsBusy(boolean mayWalk) {
		return isHeld(options.keyAttack) || isHeld(options.keyUse) || !mayWalk && (isHeld(options.keyUp) || isHeld(options.keyDown)
			|| isHeld(options.keyLeft) || isHeld(options.keyRight) || isHeld(options.keyJump) || isHeld(options.keyShift));
	}

	/** The player crouches, and not this class. */
	boolean playerSneaks(LocalPlayer player) {
		return options.toggleCrouch().get() ? player.isShiftKeyDown() : isHeld(options.keyShift);
	}

	private static boolean isHeld(KeyMapping mapping) {
		InputConstants.Key key = KeyBindingHelper.getBoundKeyOf(mapping);
		var window = Minecraft.getInstance().getWindow();
		return switch (key.getType()) {
			case KEYSYM -> key.getValue() != InputConstants.UNKNOWN.getValue() && InputConstants.isKeyDown(window, key.getValue());
			case MOUSE -> GLFW.glfwGetMouseButton(window.handle(), key.getValue()) == GLFW.GLFW_PRESS;
			case SCANCODE -> false;
		};
	}
}
