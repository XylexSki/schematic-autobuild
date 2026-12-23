package dev.autobuild;

import dev.autobuild.Config.Supplies;
import java.util.Locale;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Saves a checkpoint on every layer and brings the player back to it. */
final class Homes {
	private static final int MAIN = 0;
	private static final int BACKUP = 1;
	/** Servers count down a few seconds before they teleport. */
	private static final int TELEPORT_TICKS = 300;
	private static final int SETTLE_TICKS = 20;
	private static final int WALL_TICKS = 10;
	private static final int USELESS_RETURNS = 3;

	private final Config config;
	private final Typing typing;
	private final Vec3[] saved = new Vec3[2];
	private final int[] savedLayer = new int[2];
	private int saving = -1;
	private int returning = -1;
	private int waited;
	private int inWall;
	private int useless;
	private int blocksAtReturn;
	/** Returning did not help here, so leave the player alone until the next layer. */
	private int givenUp;

	Homes(Config config, Typing typing) {
		this.config = config;
		this.typing = typing;
	}

	void reset() {
		for (int i = 0; i < 2; i++) {
			saved[i] = null;
			savedLayer[i] = Integer.MIN_VALUE;
		}
		useless = 0;
		blocksAtReturn = -1;
		givenUp = Integer.MIN_VALUE;
		stop();
	}

	void stop() {
		saving = -1;
		returning = -1;
		inWall = 0;
		typing.stop();
	}

	private boolean isOn(int home) {
		return config.useHome.get() && config.supplies.get() != Supplies.OFF
			&& (home == MAIN || config.useBackup.get() && config.backupSlot.asInt() != config.homeSlot.asInt());
	}

	private int slot(int home) {
		return (home == MAIN ? config.homeSlot : config.backupSlot).asInt();
	}

	boolean isReturning() {
		return returning >= 0;
	}

	/** Saves this spot when the layer has no checkpoint yet. Returns true while the player has to stand still for it. */
	boolean save(LocalPlayer player, Plan plan, int layer) {
		if (saving >= 0) {
			if (!typing.tick(player) && ++waited > SETTLE_TICKS) {
				saved[saving] = player.position();
				savedLayer[saving] = layer;
				AutoBuild.debug("Saved home {} at {}", slot(saving), player.blockPosition());
				saving = -1;
			}
			return true;
		}
		for (int home = MAIN; home <= BACKUP; home++) {
			if (isOn(home) && savedLayer[home] != layer && isSafe(player, plan, home)) {
				saving = home;
				waited = 0;
				if (!teleports(player)) {
					typing.type("delhome " + slot(home));
					typing.type("sethome " + slot(home));
				}
				return true;
			}
		}
		return false;
	}

	/** Goes back with /tp, so nothing has to be saved on the server. */
	private boolean teleports(LocalPlayer player) {
		return config.supplies.get() == Supplies.GIVE || !Typing.knows(player, "home");
	}

	/** Dry, on solid ground, and never filled by the schematic. The backup needs this for all blocks around, too. */
	private static boolean isSafe(LocalPlayer player, Plan plan, int radius) {
		if (!player.onGround() || player.isInWater()) {
			return false;
		}
		BlockPos feet = player.blockPosition();
		WorldGround ground = new WorldGround(player);
		for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-radius, 0, -radius), feet.offset(radius, 0, radius))) {
			if (!(Math.abs(ground.floor(pos.getX(), pos.getY(), pos.getZ()) - player.getY()) < 0.1) || plan.at(pos) != null || plan.at(pos.above()) != null) {
				return false;
			}
		}
		return true;
	}

	/** Starts to go back when the player fell or suffocates. */
	boolean check(LocalPlayer player, int layer, int blocks) {
		if (isReturning() || saving >= 0 || layer == givenUp) {
			return isReturning();
		}
		inWall = player.isInWall() ? inWall + 1 : 0;
		double lowest = layer + config.layerFall.lo();
		boolean stuck = inWall > WALL_TICKS;
		// Doors come last and have no height of their own.
		if (!stuck && !(config.layerFailsafe.get() && layer != Integer.MAX_VALUE && player.getY() < lowest)) {
			return false;
		}
		if (blocks != blocksAtReturn) {
			useless = 0;
		}
		blocksAtReturn = blocks;
		boolean backup = isUsable(BACKUP, stuck, lowest);
		if (useless >= (backup ? 2 : 1) * USELESS_RETURNS) {
			givenUp = layer;
			return false;
		}
		int home = backup && (stuck || useless >= USELESS_RETURNS) || !isUsable(MAIN, stuck, lowest) ? BACKUP : MAIN;
		if (!isUsable(home, stuck, lowest)) {
			return false;
		}
		useless++;
		go(player, home);
		return true;
	}

	/** A home below the limit would only start the next return. */
	private boolean isUsable(int home, boolean stuck, double lowest) {
		return isOn(home) && saved[home] != null && (stuck || saved[home].y >= lowest);
	}

	private void go(LocalPlayer player, int home) {
		returning = home;
		waited = 0;
		inWall = 0;
		Vec3 to = saved[home];
		typing.type(teleports(player) ? String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f", to.x, to.y, to.z) : "home " + slot(home));
	}

	/** Waits for the teleport. Returns false when no home works. */
	boolean goBack(LocalPlayer player) {
		if (typing.tick(player)) {
			return true;
		}
		if (player.position().distanceTo(saved[returning]) < 2) {
			returning = -1;
		} else if (++waited > TELEPORT_TICKS) {
			if (returning == MAIN && isOn(BACKUP) && saved[BACKUP] != null) {
				go(player, BACKUP);
			} else {
				returning = -1;
				return false;
			}
		}
		return true;
	}
}
