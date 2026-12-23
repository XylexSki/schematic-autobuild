package dev.autobuild;

import dev.autobuild.PathSearch.Move;
import dev.autobuild.PathSearch.Spot;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Follows a path with the movement keys: it walks, sprints, swims and jumps. */
final class Walker {
	private static final int STUCK_TICKS = 40;
	/** How far from the middle of a block to walk. Small enough for paths one block wide. */
	private static final double STRAY = 0.12;
	private static final double SWAY = 2;
	/** The game does not let hungrier players sprint. */
	private static final int SPRINT_FOOD = 6;
	/** Jumps start this far from the middle of the block or later, but before the edge. */
	private static final double TAKE_OFF = 0.35;
	private static final double LAST_CHANCE = 0.45;
	/** Longer jumps than this need a sprint. */
	private static final double WALKED_LEAP = 2.5;
	private static final int LEAP_TRIES = 2;
	/** Speed that is left after a tick in the air. */
	private static final double AIR = 0.91;

	private final Config config;
	private final Random random;
	private final Keys keys;
	private final Aim aim;
	private Deque<Spot> path = new ArrayDeque<>();
	private Vec3 end;
	private int leadTicks;
	private int slowTicks;
	private double best;
	private int leapTries;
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

	/** The path includes the spot where the player is. End is where the feet have to be on the last block. */
	void start(Deque<Spot> way, Vec3 end) {
		path = way;
		this.end = end;
		if (path.size() > 1) {
			Spot start = path.removeFirst();
			if (path.getFirst().move() == Move.LEAP) {
				// A jump starts in the middle of the block.
				path.addFirst(start);
			}
		}
		leadTicks = Builder.ticks(config.eagleLead.sample(random));
		pause = 1 + random.nextInt(4);
		steps = random.nextInt(100);
		pitch = 14 + random.nextInt(18);
		leapTries = 0;
		reset();
	}

	private void reset() {
		best = Double.MAX_VALUE;
		slowTicks = 0;
		// The last spot was checked for a click from exactly there, and a jump needs a straight line.
		double stray = path.size() > 1 && !isBeforeLeap() ? STRAY : 0;
		strayX = (random.nextDouble() * 2 - 1) * stray;
		strayZ = (random.nextDouble() * 2 - 1) * stray;
	}

	private boolean isBeforeLeap() {
		return path.size() > 1 && path.stream().skip(1).findFirst().orElseThrow().move() == Move.LEAP;
	}

	/** The spots that are left. Empty when the player does not walk. */
	List<Vec3> way() {
		return path.stream().map(Walker::middle).toList();
	}

	void stop() {
		path.clear();
	}

	/** In the air on the way to the next spot. Letting go of the keys now would mean a fall. */
	boolean isJumping(LocalPlayer player) {
		return !path.isEmpty() && !player.onGround() && !player.isInWater() && player.getY() > lowest(path.getFirst()) - 1.1;
	}

	private static double lowest(Spot next) {
		return next.from() == null ? next.floor() : Math.min(next.floor(), next.from().floor());
	}

	/** Can sprint at all, now. */
	static boolean canSprint(LocalPlayer player) {
		return player.getFoodData().getFoodLevel() > SPRINT_FOOD || player.getAbilities().mayfly;
	}

	/** Returns true while walking. */
	boolean tick(LocalPlayer player) {
		while (!path.isEmpty() && isAt(player)) {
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
		Spot next = path.getFirst();
		boolean last = path.size() == 1;
		Vec3 way = (last ? end : middle(next).add(strayX, 0, strayZ)).subtract(player.position()).multiply(1, 0, 1);
		double distance = way.horizontalDistance();
		if (distance < best - 0.05) {
			best = distance;
			slowTicks = 0;
		} else if (++slowTicks > STUCK_TICKS) {
			path.clear();
			return false;
		}
		if (player.onGround() && player.getY() < lowest(next) - 1.1) {
			// Fell off. The next search starts from here.
			path.clear();
			return false;
		}
		float yaw = Clicks.yaw(way);
		steps++;
		if (next.move() == Move.LEAP && !hasLanded(player, next)) {
			leap(player, next, distance, yaw);
			return !path.isEmpty();
		}
		aim.look(player, distance < 0.1 ? player.getYRot() : yaw + (float) (SWAY * Math.sin(steps / 7.0)), (float) (pitch + SWAY * Math.sin(steps / 11.0)), false);
		boolean facing = Math.abs(Mth.wrapDegrees(yaw - player.getYRot())) < 35;
		boolean water = player.isInWater();
		boolean up = next.floor() - player.getY() > 0.6 && !water;
		boolean drop = next.floor() - player.getY() < -0.6 || next.move() == Move.SWIM;
		boolean careful = !up && !drop && !water;
		boolean sneak = careful && (last && distance < 0.6 || !isBeforeLeap() && isEdgeAhead(player, way.normalize()));
		boolean run = config.sprint.get() && canSprint(player) && careful && !sneak && !isBeforeLeap() && distance > 2;
		// A sprint ends when the forward key goes up for a moment.
		boolean brake = player.isSprinting() && !water && (sneak || up || drop || last && distance < 1.2);
		keys.walk(facing && !brake, water || up && facing && distance < 1.4 && player.onGround(), sneak, run);
		return true;
	}

	private static Vec3 middle(Spot spot) {
		return new Vec3(spot.pos().getX() + 0.5, spot.floor(), spot.pos().getZ() + 0.5);
	}

	private boolean isAt(LocalPlayer player) {
		Spot spot = path.getFirst();
		boolean last = path.size() == 1;
		Vec3 goal = last ? end : middle(spot);
		double distance = goal.subtract(player.position()).horizontalDistance();
		return distance < (last ? 0.15 : isBeforeLeap() ? 0.2 : 0.35) && Math.abs(player.getY() - spot.floor()) < (spot.move() == Move.SWIM ? 1 : 0.3);
	}

	// ---- jumps over a gap ----

	private static Vec3 line(Spot leap) {
		return middle(leap).subtract(middle(leap.from())).multiply(1, 0, 1);
	}

	/** Blocks from the middle of the block where the jump starts. */
	private static double along(LocalPlayer player, Spot leap) {
		return player.position().subtract(middle(leap.from())).dot(line(leap).normalize());
	}

	private static boolean hasLanded(LocalPlayer player, Spot leap) {
		return player.onGround() && along(player, leap) > line(leap).length() - 0.9;
	}

	/** Runs to the edge, jumps at the last moment and steers, so that it lands near the middle. */
	private void leap(LocalPlayer player, Spot to, double distance, float yaw) {
		aim.look(player, yaw, (float) pitch, false);
		boolean run = line(to).length() > WALKED_LEAP;
		if (!player.onGround()) {
			keys.walk(!glidesTo(player, to, distance), false, false, run);
			return;
		}
		boolean straight = Math.abs(Mth.wrapDegrees(yaw - player.getYRot())) < 4;
		double along = along(player, to);
		if (along >= TAKE_OFF && run && !player.isSprinting()) {
			if (++leapTries > LEAP_TRIES) {
				path.clear();
				return;
			}
			// Too slow. Go back to the middle and start again.
			path.addFirst(to.from());
			reset();
			keys.walk(false, false, true, false);
			return;
		}
		// Too fast is as bad as too slow, so a sprint ends before a short jump.
		boolean brake = player.isSprinting() && !run;
		boolean jump = straight && !brake && along >= TAKE_OFF;
		keys.walk(straight && !brake, jump, !jump && along > LAST_CHANCE, run);
	}

	/** Whether the player gets there without the forward key. */
	private static boolean glidesTo(LocalPlayer player, Spot to, double distance) {
		Vec3 speed = player.getDeltaMovement();
		double y = player.getY();
		double fall = speed.y;
		int ticks = 0;
		while (y > to.floor() && ticks < 60) {
			y += fall;
			fall = (fall - 0.08) * 0.98;
			ticks++;
		}
		return speed.horizontalDistance() * (1 - Math.pow(AIR, ticks)) / (1 - AIR) > distance - 0.1;
	}

	/** Nothing to stand on where the player would be after the eagle lead time. */
	private boolean isEdgeAhead(LocalPlayer player, Vec3 way) {
		Vec3 ahead = player.getDeltaMovement().multiply(leadTicks, 0, leadTicks).add(way.scale(0.1));
		AABB feet = player.getBoundingBox().move(ahead).expandTowards(0, -1.1, 0);
		return player.onGround() && player.level().noCollision(player, feet.setMaxY(player.getY() - 0.01));
	}
}
