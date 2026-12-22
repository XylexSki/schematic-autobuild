package dev.autobuild;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;

/** Finds every spot the player can walk to, nearest first. It can be spread over several ticks. */
public final class PathSearch {
	public interface Ground {
		/** Height of the feet when standing in this block space, or NaN when nobody can or should stand there. */
		double floor(int x, int y, int z);

		/** Whether a standing player fits in this column with the feet at this height. */
		boolean fits(int x, double feet, int z);
	}

	public record Spot(BlockPos pos, double floor, double cost, Spot from) {
	}

	private static final double STEP = 0.6;
	private static final double JUMP = 1.2;
	private static final double DROP = 3;
	/** Extra cost of a drop the player cannot jump back up. */
	static final double NO_WAY_BACK = 30;
	/** shortcut: covers roughly a 90 by 90 floor, raise it if bigger builds stop with "cannot be reached". */
	private static final int LIMIT = 8000;

	private final Ground ground;
	private final PriorityQueue<Spot> open = new PriorityQueue<>(Comparator.comparingDouble(Spot::cost));
	private final Long2ObjectOpenHashMap<Spot> done = new Long2ObjectOpenHashMap<>();

	public PathSearch(Ground ground, BlockPos start, double floor) {
		this.ground = ground;
		open.add(new Spot(start, floor, 0, null));
	}

	/** Returns true when every spot up to this cost is found. Call it again with a higher cost to go on. */
	public boolean work(long deadline, double cost) {
		while (!open.isEmpty() && open.peek().cost <= cost && done.size() < LIMIT) {
			if (System.nanoTime() > deadline) {
				return false;
			}
			Spot spot = open.poll();
			if (done.putIfAbsent(spot.pos.asLong(), spot) == null) {
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						if (dx != 0 || dz != 0) {
							step(spot, dx, dz);
						}
					}
				}
			}
		}
		return true;
	}

	private void step(Spot from, int dx, int dz) {
		int x = from.pos.getX() + dx;
		int z = from.pos.getZ() + dz;
		boolean diagonal = dx != 0 && dz != 0;
		for (int y = from.pos.getY() + 1; y >= from.pos.getY() - 4; y--) {
			double floor = ground.floor(x, y, z);
			if (Double.isNaN(floor)) {
				continue;
			}
			double rise = floor - from.floor;
			boolean flat = Math.abs(rise) <= STEP;
			double high = Math.max(floor, from.floor);
			if (rise > JUMP || rise < -DROP || diagonal && !flat || !ground.fits(x, high, z) || !ground.fits(from.pos.getX(), high, from.pos.getZ())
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
			BlockPos pos = new BlockPos(x, y, z);
			if (!done.containsKey(pos.asLong())) {
				open.add(new Spot(pos, floor, from.cost + Math.hypot(dx, dz) + (flat ? 0 : Math.abs(rise))
					+ (rise < -JUMP ? NO_WAY_BACK : 0), from));
			}
			return;
		}
	}

	public Spot at(BlockPos pos) {
		return done.get(pos.asLong());
	}

	public Collection<Spot> spots() {
		return done.values();
	}

	public static Deque<Spot> path(Spot goal) {
		Deque<Spot> path = new ArrayDeque<>();
		for (Spot spot = goal; spot != null; spot = spot.from) {
			path.addFirst(spot);
		}
		return path;
	}
}
