package dev.autobuild;

import java.util.Comparator;
import java.util.List;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** The players who build together. Each layer is split between them like a pizza. In the same order for all of them, so each has the same color on every screen. */
record Team(List<AbstractClientPlayer> players, BlockPos center) {
	private static final double RANGE = 64;
	/** Based on the colors of Okabe and Ito, which color-blind people can tell apart too. */
	private static final int[] COLORS = {0xFFF5A623, 0xFF7A86FF, 0xFF2BC79B, 0xFFF0E442, 0xFFEE8FC4, 0xFFFF6A3D, 0xFF56B4E9, 0xFFD8D8D8};

	/** Only the player when Teamwork is off or nobody else is near. */
	static Team of(LocalPlayer player, Config config, Plan plan) {
		return new Team(player.level().players().stream().filter(other -> other == player || config.teamwork.get() && !other.isSpectator() && other.distanceTo(player) < RANGE)
			.map(AbstractClientPlayer.class::cast).sorted(Comparator.comparing(Player::getUUID)).toList(), plan.center());
	}

	boolean isAlone() {
		return players.size() < 2;
	}

	/** Whose part of its layer this is. */
	AbstractClientPlayer owner(BlockPos pos) {
		return players.get(slice(pos.getX() - center.getX(), pos.getZ() - center.getZ(), players.size()));
	}

	/** shortcut: 8 colors, the ninth player has the same as the first. Add more if bigger teams need them. */
	int color(Player player) {
		return COLORS[players.indexOf(player) % COLORS.length];
	}

	/** Which of the equal pizza slices around the middle this spot is in. */
	static int slice(int dx, int dz, int slices) {
		return Math.clamp((int) ((Mth.atan2(dz, dx) + Math.PI) / (2 * Math.PI) * slices), 0, slices - 1);
	}
}
