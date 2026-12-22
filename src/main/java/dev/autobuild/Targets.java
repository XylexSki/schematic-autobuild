package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Plan.Cell;
import dev.autobuild.Plan.Layer;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.StreamSupport;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Picks the next block, and in Auto mode the place to build it from. The work is spread over ticks. */
final class Targets {
	record Target(Cell cell, Click click) {
	}

	private static final int REACH = 5;
	private static final double TEAM_RANGE = 64;
	/** Path costs: close by, then without a drop the player cannot jump back up, then everything. */
	private static final double[] RANGES = {8, PathSearch.NO_WAY_BACK, Double.MAX_VALUE};

	private final Config config;
	private final Plan plan;
	private final Predicate<Cell> hasItem;
	private Vec3 nearFrom;
	private Layer nearLayer;
	private Iterator<Cell> near;
	private PathSearch search;
	private int range;
	private Iterator<Cell> far;
	private Cell farCell;
	private Iterator<PathSearch.Spot> spots;
	private int spotsToSkip;

	Targets(Config config, Plan plan, Predicate<Cell> hasItem) {
		this.config = config;
		this.plan = plan;
		this.hasItem = hasItem;
	}

	/** Forget everything that depends on where the player is or on the blocks around. */
	void reset() {
		near = null;
		search = null;
	}

	/** Looks for a block to place from here. Null means none so far: ask isNearDone. */
	Target near(LocalPlayer player, Layer layer, int tick, long deadline) {
		Vec3 feet = player.position();
		if (near == null || nearLayer != layer || nearFrom.distanceTo(feet) > 0.25) {
			nearFrom = feet;
			nearLayer = layer;
			BlockPos eye = BlockPos.containing(player.getEyePosition());
			near = StreamSupport.stream(BlockPos.withinManhattan(eye, REACH, REACH, REACH).spliterator(), false)
				.map(plan::at).filter(cell -> cell != null && cell.isOpen() && (layer == null || cell.layer() == layer))
				// Farthest first, so close blocks do not hide the ones behind them.
				.sorted(order(player, -1)).toList().iterator();
		}
		while (near.hasNext() && System.nanoTime() < deadline) {
			Cell cell = near.next();
			plan.refresh(cell);
			if (cell.isOpen() && cell.skipUntil <= tick && hasItem.test(cell)) {
				Click click = click(player, cell, feet, layer != null);
				if (click != null) {
					return new Target(cell, click);
				}
			}
		}
		return null;
	}

	boolean isNearDone() {
		return near != null && !near.hasNext();
	}

	/**
	 * Looks for a spot to walk to. Null means none so far. With onTop, only spots level with the layer or higher count.
	 * Without it, a block that has no spot at all is marked as blocked.
	 */
	PathSearch.Spot far(LocalPlayer player, Layer layer, boolean onTop, int tick, long deadline) {
		if (search == null) {
			search = new PathSearch(new WorldGround(player), player.blockPosition(), player.getY());
			range = 0;
			listFar(player, layer);
		}
		while (search.work(deadline, RANGES[range]) && System.nanoTime() < deadline) {
			if (farCell == null) {
				if (!far.hasNext() && range < RANGES.length - 1) {
					range++;
					listFar(player, layer);
					continue;
				}
				if (!far.hasNext()) {
					search = null;
					return null;
				}
				Cell cell = far.next();
				plan.refresh(cell);
				if (!cell.isOpen() || cell.skipUntil > tick || !hasItem.test(cell)) {
					continue;
				}
				farCell = cell;
				spots = spotsNear(cell, layer, onTop);
				spotsToSkip = cell.tries;
			}
			if (!spots.hasNext() && (onTop || range < RANGES.length - 1)) {
				farCell = null;
				continue;
			}
			if (!spots.hasNext()) {
				plan.block(farCell, farCell.tries > 0 ? "could not be clicked from any spot tried" : Clicks.whyNot(player.level(), farCell));
				farCell = null;
				continue;
			}
			PathSearch.Spot spot = spots.next();
			if (click(player, farCell, stand(spot), true) != null) {
				// An earlier walk to this spot did not work out, so try the next one.
				if (spotsToSkip-- > 0) {
					continue;
				}
				farCell.tries++;
				search = null;
				return spot;
			}
		}
		return null;
	}

	private void listFar(LocalPlayer player, Layer layer) {
		double reach = RANGES[range] + REACH + 1;
		farCell = null;
		// shortcut: sorts the whole layer, use a spatial index if layers above 100,000 blocks stutter.
		far = layer.cells.stream().filter(cell -> cell.isOpen() && cell.pos.distToCenterSqr(player.position()) < reach * reach)
			.sorted(order(player, 1)).toList().iterator();
	}

	/** True when the last call to far went through the whole layer. */
	boolean isFarDone() {
		return search == null;
	}

	/** High spots first: a wall can only be continued from its top. */
	private Iterator<PathSearch.Spot> spotsNear(Cell cell, Layer layer, boolean onTop) {
		return StreamSupport.stream(BlockPos.betweenClosed(cell.pos.offset(-REACH, -REACH - 1, -REACH), cell.pos.offset(REACH, REACH, REACH)).spliterator(), false)
			.map(search::at).filter(spot -> spot != null && (!onTop || isOnTop(spot.floor(), layer)))
			.sorted(Comparator.comparing((PathSearch.Spot spot) -> !isOnTop(spot.floor(), layer)).thenComparing(PathSearch.Spot::cost)).toList().iterator();
	}

	static boolean isOnTop(double feet, Layer layer) {
		return feet > layer.y - 0.01;
	}

	private static Vec3 stand(PathSearch.Spot spot) {
		// The start is where the player already is, which is rarely the middle of the block.
		return new Vec3(spot.pos().getX() + 0.5, spot.floor(), spot.pos().getZ() + 0.5);
	}

	private Click click(LocalPlayer player, Cell cell, Vec3 feet, boolean mayJump) {
		ItemStack held = player.getMainHandItem();
		ItemStack stack = held.is(cell.item) ? held : new ItemStack(cell.item);
		return mayJump && cell.pos.equals(BlockPos.containing(feet)) ? Clicks.findBelow(player, plan, cell, feet, stack)
			: Clicks.find(player, plan, cell, feet, stack, config.alwaysShift.get());
	}

	/** Lowest first, then the own slice, then redstone sources last, then by distance. */
	private Comparator<Cell> order(LocalPlayer player, int nearestFirst) {
		Comparator<Cell> order = Comparator.comparingInt(cell -> cell.pos.getY());
		if (config.teamwork.get()) {
			List<UUID> team = player.level().players().stream().filter(p -> !p.isSpectator() && p.distanceTo(player) < TEAM_RANGE)
				.map(p -> p.getUUID()).sorted().toList();
			int me = team.indexOf(player.getUUID());
			BlockPos center = plan.center();
			order = order.thenComparing(cell -> slice(cell.pos.getX() - center.getX(), cell.pos.getZ() - center.getZ(), team.size()) != me);
		}
		return order.thenComparing(cell -> cell.wanted.isSignalSource()).thenComparingDouble(cell -> nearestFirst * cell.pos.distToCenterSqr(player.position()));
	}

	/** Which of the equal pizza slices around the middle this spot is in. */
	static int slice(int dx, int dz, int slices) {
		return Math.clamp((int) ((Mth.atan2(dz, dx) + Math.PI) / (2 * Math.PI) * slices), 0, slices - 1);
	}
}
