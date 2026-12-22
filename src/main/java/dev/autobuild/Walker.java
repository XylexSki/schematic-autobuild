package dev.autobuild;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Follows a path with the walking keys. */
final class Walker {
	private static final int STUCK_TICKS = 40;
	/** How far from the middle of a block to walk. Small enough for paths one block wide. */
	private static final double STRAY = 0.12;
	private static final double SWAY = 2;

	private final Config config;
	private final Random random;
	private final Keys keys;
	private final Aim aim;
	private Deque<PathSearch.Spot> path = new ArrayDeque<>();
	private int leadTicks;
	private int slowTicks;
	private double best;
	private boolean stuck;
	private int pause;
	private int steps;
	private double pitch;
	private double strayX;
	private double strayZ;

	Walker(Config config, Random random, Keys keys, Aim aim) {
		this.config = config;
		this.random = random;
		this.keys = keys;
		this.aim = aim;
	}

	void start(PathSearch.Spot goal) {
		path = PathSearch.path(goal);
		if (path.size() > 1) {
			path.removeFirst();
		}
		leadTicks = Builder.ticks(config.eagleLead.sample(random));
		pause = 1 + random.nextInt(4);
		steps = random.nextInt(100);
		pitch = 14 + random.nextInt(18);
		stuck = false;
		reset();
	}

	private void reset() {
		best = Double.MAX_VALUE;
		slowTicks = 0;
		// The last spot was checked for a click from its middle.
		double stray = path.size() > 1 ? STRAY : 0;
		strayX = (random.nextDouble() * 2 - 1) * stray;
		strayZ = (random.nextDouble() * 2 - 1) * stray;
	}

	void stop() {
		path.clear();
		stuck = false;
	}

	/** Did not get any closer for two seconds. */
	boolean isStuck() {
		return stuck;
	}

	/** Returns true while walking. */
	boolean tick(LocalPlayer player) {
		while (!path.isEmpty() && isAt(player, path.getFirst(), path.size() == 1)) {
			path.removeFirst();
			reset();
		}
		if (path.isEmpty()) {
			return false;
		}
		if (pause > 0) {
			pause--;
			return true;
		}
		PathSearch.Spot next = path.getFirst();
		Vec3 way = new Vec3(next.pos().getX() + 0.5 + strayX - player.getX(), 0, next.pos().getZ() + 0.5 + strayZ - player.getZ());
		double distance = way.horizontalDistance();
		if (distance < best - 0.05) {
			best = distance;
			slowTicks = 0;
		} else if (++slowTicks > STUCK_TICKS) {
			path.clear();
			stuck = true;
			return false;
		}
		float yaw = Clicks.yaw(way);
		steps++;
		boolean close = distance < 0.1;
		aim.look(player, close ? player.getYRot() : yaw + (float) (SWAY * Math.sin(steps / 7.0)), (float) (pitch + SWAY * Math.sin(steps / 11.0)), 1);
		boolean facing = Math.abs(Mth.wrapDegrees(yaw - player.getYRot())) < 35;
		boolean up = next.floor() - player.getY() > 0.6;
		boolean last = path.size() == 1;
		boolean drop = next.floor() - player.getY() < -0.6;
		boolean sneak = last && distance < 0.6 && !up && !drop || !drop && !up && isEdgeAhead(player, way.normalize());
		keys.walk(facing, up && facing && distance < 1.4 && player.onGround(), sneak);
		return true;
	}

	private static boolean isAt(LocalPlayer player, PathSearch.Spot spot, boolean last) {
		double distance = Math.hypot(spot.pos().getX() + 0.5 - player.getX(), spot.pos().getZ() + 0.5 - player.getZ());
		return distance < (last ? 0.15 : 0.35) && Math.abs(player.getY() - spot.floor()) < 0.3;
	}

	/** Nothing to stand on where the player would be after the eagle lead time. */
	private boolean isEdgeAhead(LocalPlayer player, Vec3 way) {
		Vec3 ahead = player.getDeltaMovement().multiply(leadTicks, 0, leadTicks).add(way.scale(0.1));
		AABB feet = player.getBoundingBox().move(ahead).expandTowards(0, -1.1, 0);
		return player.onGround() && player.level().noCollision(player, feet.setMaxY(player.getY() - 0.01));
	}
}
