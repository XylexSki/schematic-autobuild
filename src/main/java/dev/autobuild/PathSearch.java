package dev.autobuild;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;

/** Finds the spots the player can get to on foot: walking, jumping over gaps, swimming. It can be spread over several ticks. */
public final class PathSearch {
	public interface Ground {
		/** Height of the feet when standing or floating in this block space, or NaN when nobody can or should be there. */
		double floor(int x, int y, int z);

		/** Whether a standing player fits in this column with the feet at this height. */
		boolean fits(int x, double feet, int z);

		boolean isWater(int x, int y, int z);

		/** Whether missing a jump here would only cost a few hearts. */
		boolean isSafeToFall(int x, int y, int z);
	}

	public enum Move {
		WALK, JUMP, DROP, LEAP, SWIM,
		/** Jump and put a block below the feet. */
		PILLAR,
		/** Put a block over the edge and step on it. */
		BRIDGE
	}

	public record Spot(BlockPos pos, double floor, double cost, Spot from, Move move) {
	}

	static final double STEP = 0.6;
	private static final double JUMP = 1.2;
	/** Deeper falls hurt. */
	static final double DROP = 3;
	/** Feet at the top of a jump. */
	private static final double PEAK = 1.25;
	/** Blocks from the middle of one block to the next one to land on. The game allows a bit more, so there is room for a bad start. */
	private static final int WALKED_LEAP = 2;
	private static final int RUN_LEAP = 4;
	private static final double LEAP_COST = 3;
	private static final double SWIM_COST = 3;
	/** Extra cost of a drop the player cannot jump back up. */
	static final double NO_WAY_BACK = 30;
	private static final double PLACE_COST = 20;
	/** For each block too deep, which is half a heart. */
	private static final double HURT_COST = 15;
	/** Keeps a search for one block from looking everywhere else first. */
	private static final double PULL = 10;
	private static final double REACH = 4;
	/** At the goal it looks this much farther, for other sides to stand on. */
	private static final double AROUND = 30;
	/** How far a running player strays from the line, with half the body. */
	private static final double WIDE = 0.42;
	private static final double SAMPLE = 0.25;
	/** shortcut: covers roughly a 90 by 90 floor, and more only straight towards a goal. Raise it if a long way round is not found. */
	private static final int LIMIT = 8000;

	private final Ground ground;
	private final boolean jump;
	private final boolean sprint;
	private final double drop;
	private final PriorityQueue<Spot> open = new PriorityQueue<>(Comparator.comparingDouble(this::rank));
	private final Long2ObjectOpenHashMap<Spot> done = new Long2ObjectOpenHashMap<>();
	private BlockPos goal;
	private Predicate<BlockPos> mayPlace;
	/** The search is over at this cost, once it is at the goal. */
	private double end = Double.MAX_VALUE;

	/** Sprint allows longer jumps. A drop above DROP hurts, so it comes last. */
	public PathSearch(Ground ground, BlockPos start, double floor, boolean jump, boolean sprint, double drop) {
		this.ground = ground;
		this.jump = jump;
		this.sprint = sprint;
		this.drop = drop;
		open.add(new Spot(start, floor, 0, null, Move.WALK));
	}

	/** Looks around this block first, and may place blocks on the way. With null it places nothing and is done soon after it got there. */
	public PathSearch towards(BlockPos goal, Predicate<BlockPos> mayPlace) {
		this.goal = goal;
		this.mayPlace = mayPlace;
		return this;
	}

	private double rank(Spot spot) {
		return goal == null ? spot.cost : spot.cost + PULL * Math.max(0, Math.sqrt(spot.pos.distSqr(goal)) - REACH);
	}

	/** Returns true when every spot up to this cost is found. Call it again with a higher cost to go on. */
	public boolean work(long deadline, double cost) {
		while (!isDone() && rank(open.peek()) <= cost) {
			if (System.nanoTime() > deadline) {
				return false;
			}
			next();
		}
		return true;
	}

	public boolean isDone() {
		return open.isEmpty() || done.size() >= LIMIT || rank(open.peek()) > end;
	}

	/** Every spot with a lower path cost is found, so no spot closer than this is missing. */
	public double reached() {
		return open.isEmpty() ? Double.MAX_VALUE : rank(open.peek());
	}

	/** Takes the best open spot and adds the ways that go on from there. Null when there already was a better way to it. */
	public Spot next() {
		Spot spot = open.poll();
		if (done.putIfAbsent(spot.pos.asLong(), spot) != null) {
			return null;
		}
		if (goal != null && mayPlace == null && spot.pos.distSqr(goal) <= REACH * REACH) {
			end = Math.min(end, spot.cost + AROUND);
		}
		int x = spot.pos.getX();
		int y = spot.pos.getY();
		int z = spot.pos.getZ();
		if (ground.isWater(x, y, z) && ground.isWater(x, y + 1, z)) {
			// Below the surface there is only one way.
			double floor = ground.floor(x, y + 1, z);
			add(spot, spot.pos.above(), Double.isNaN(floor) ? y + 1 : floor, SWIM_COST, Move.SWIM);
			return spot;
		}
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (dx != 0 || dz != 0) {
					step(spot, dx, dz);
				}
			}
		}
		if (jump && !ground.isWater(x, y, z) && ground.fits(x, spot.floor + PEAK, z)) {
			for (Direction side : Direction.Plane.HORIZONTAL) {
				leap(spot, side.getStepX(), side.getStepZ());
			}
			if (mayPlace != null && spot.floor == y && mayPlace.test(spot.pos)) {
				add(spot, spot.pos.above(), y + 1, PLACE_COST, Move.PILLAR);
			}
		}
		if (mayPlace != null && spot.floor == y) {
			for (Direction side : Direction.Plane.HORIZONTAL) {
				BlockPos to = spot.pos.relative(side);
				if (Double.isNaN(ground.floor(to.getX(), y, to.getZ())) && ground.fits(to.getX(), y, to.getZ()) && mayPlace.test(to.below())) {
					add(spot, to, y, PLACE_COST, Move.BRIDGE);
				}
			}
		}
		return spot;
	}

	private void add(Spot from, BlockPos pos, double floor, double cost, Move move) {
		if (!done.containsKey(pos.asLong())) {
			open.add(new Spot(pos, floor, from.cost + cost, from, move));
		}
	}

	/** With blocks to place there is always a way back. */
	private double noWayBack(double rise) {
		return mayPlace == null && rise < -JUMP ? NO_WAY_BACK : 0;
	}

	private void step(Spot from, int dx, int dz) {
		int x = from.pos.getX() + dx;
		int z = from.pos.getZ() + dz;
		boolean diagonal = dx != 0 && dz != 0;
		for (int y = from.pos.getY() + 1; y >= from.pos.getY() - drop - 1; y--) {
			double floor = ground.floor(x, y, z);
			if (Double.isNaN(floor)) {
				continue;
			}
			double rise = floor - from.floor;
			boolean flat = Math.abs(rise) <= STEP;
			double high = Math.max(floor, from.floor);
			if (rise > (jump ? JUMP : STEP) || rise < -drop || diagonal && !flat || !ground.fits(x, high, z) || !ground.fits(from.pos.getX(), high, from.pos.getZ())
				|| diagonal && !(ground.fits(x, high, from.pos.getZ()) && ground.fits(from.pos.getX(), high, z))) {
				continue;
			}
			boolean clear = true;
			for (double fall = high - 1; fall > floor; fall--) {
				clear &= ground.fits(x, fall, z);
			}
			if (!clear) {
				return;
			}
			// Diagonal shortcuts over a hole are not safe on foot.
			if (diagonal && Double.isNaN(ground.floor(x, y, from.pos.getZ())) && Double.isNaN(ground.floor(from.pos.getX(), y, z))) {
				continue;
			}
			boolean swim = ground.isWater(x, y, z);
			add(from, new BlockPos(x, y, z), floor, Math.hypot(dx, dz) * (swim ? SWIM_COST : 1) + (flat ? 0 : Math.abs(rise)) + noWayBack(rise) + HURT_COST * Math.max(0, -rise - DROP),
				swim ? Move.SWIM : flat ? Move.WALK : rise > 0 ? Move.JUMP : Move.DROP);
			return;
		}
	}

	/** Jumps over a hole, straight ahead. Diagonal gaps are walked around. */
	private void leap(Spot from, int dx, int dz) {
		for (int far = 1; far <= (sprint ? RUN_LEAP : WALKED_LEAP); far++) {
			int x = from.pos.getX() + dx * far;
			int z = from.pos.getZ() + dz * far;
			if (!ground.fits(x, from.floor + PEAK, z)) {
				return;
			}
			for (int y = from.pos.getY() + 1; y >= from.pos.getY() - 3; y--) {
				double floor = ground.floor(x, y, z);
				if (Double.isNaN(floor)) {
					continue;
				}
				double rise = floor - from.floor;
				// The longest jump only works when it does not have to end higher.
				if (far > 1 && rise > -DROP && rise < (far == RUN_LEAP ? 0.01 : 1.01) && !ground.isWater(x, y, z)) {
					add(from, new BlockPos(x, y, z), floor, far + LEAP_COST + noWayBack(rise), Move.LEAP);
				}
				if (rise > -STEP) {
					// No hole here, so from now on walking does it.
					return;
				}
				break;
			}
			if (!ground.fits(x, from.floor, z) || !ground.isSafeToFall(x, from.pos.getY(), z)) {
				return;
			}
		}
	}

	public Spot at(BlockPos pos) {
		return done.get(pos.asLong());
	}

	public Collection<Spot> spots() {
		return done.values();
	}

	/** The way to this spot, without the spots that a straight run passes anyway. */
	public Deque<Spot> path(Spot goal) {
		List<Spot> all = new ArrayList<>();
		for (Spot spot = goal; spot != null; spot = spot.from) {
			all.add(spot);
		}
		Collections.reverse(all);
		Deque<Spot> path = new ArrayDeque<>();
		path.add(all.getFirst());
		for (int i = 0; i < all.size() - 1;) {
			int to = i + 1;
			while (to + 1 < all.size() && all.get(to).move == Move.WALK && all.get(to + 1).move == Move.WALK && isStraight(all.get(i), all.get(to + 1))) {
				to++;
			}
			path.add(all.get(to));
			i = to;
		}
		return path;
	}

	/** Solid ground of the same height everywhere on the line, wide enough for the whole body. */
	private boolean isStraight(Spot a, Spot b) {
		double dx = b.pos.getX() - a.pos.getX();
		double dz = b.pos.getZ() - a.pos.getZ();
		int samples = Mth.ceil(Math.hypot(dx, dz) / SAMPLE);
		for (int i = 0; i <= samples; i++) {
			double x = a.pos.getX() + 0.5 + dx * i / samples;
			double z = a.pos.getZ() + 0.5 + dz * i / samples;
			for (int corner = 0; corner < 4; corner++) {
				if (ground.floor(Mth.floor(x + (corner % 2 == 0 ? WIDE : -WIDE)), a.pos.getY(), Mth.floor(z + (corner < 2 ? WIDE : -WIDE))) != a.floor) {
					return false;
				}
			}
		}
		return true;
	}

	/** The blocks to place on the way to this spot. */
	public static List<BlockPos> placed(Spot goal) {
		List<BlockPos> placed = new ArrayList<>();
		for (Spot spot = goal; spot != null; spot = spot.from) {
			if (spot.move == Move.PILLAR) {
				placed.add(spot.from.pos);
			} else if (spot.move == Move.BRIDGE) {
				placed.add(spot.pos.below());
			}
		}
		return placed;
	}
}
