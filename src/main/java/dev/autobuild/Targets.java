package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.PathSearch.Move;
import dev.autobuild.Plan.Cell;
import dev.autobuild.Plan.Layer;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Picks the next block, and in Auto mode the place to build it from. The work is spread over ticks. */
final class Targets {
	record Target(Cell cell, Click click) {
	}

	/** Where the feet have to be on a spot, and the way there. */
	record Stand(PathSearch.Spot spot, Vec3 feet, Deque<PathSearch.Spot> path) {
	}

	private static final int REACH = 5;
	/** From the middle of a block to a bit over its edge. Crouching keeps the player from falling up to 0.8. */
	private static final double EDGE = 0.7;
	private static final int EDGE_REACH = 3;
	private static final int SCAFFOLD_CELLS = 5;
	/** The player may have left the way up again for another block. */
	private static final int SCAFFOLD_TRIES = 3;
	private static final int SCAFFOLD_REACH = 7;
	/** How much farther to go for a way that ends on top of the wall, where the player can go on building. */
	private static final double DETOUR = 10;
	/** One and a half hearts, only for players with at least this health, and with blocks to get up again. */
	private static final double DEEP_DROP = 6;
	private static final float HEALTHY = 14;
	private static final double TEAM_RANGE = 64;
	/** Path costs: close by, then without a drop the player cannot jump back up, then everything. */
	private static final double[] RANGES = {8, PathSearch.NO_WAY_BACK, Double.MAX_VALUE};

	private final Config config;
	private final Plan plan;
	private final Predicate<Cell> hasItem;
	private Vec3 nearFrom;
	private Layer nearLayer;
	private Iterator<Cell> near;
	private WorldGround ground;
	private PathSearch search;
	private int range;
	private Iterator<Cell> far;
	private Cell farCell;
	private Iterator<Stand> stands;
	private int standsToSkip;
	private Iterator<Cell> hard;
	private PathSearch.Spot way;

	Targets(Config config, Plan plan, Predicate<Cell> hasItem) {
		this.config = config;
		this.plan = plan;
		this.hasItem = hasItem;
	}

	/** Forget everything that depends on where the player is or on the blocks around. */
	void reset() {
		near = null;
		search = null;
		hard = null;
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
	Stand far(LocalPlayer player, Layer layer, boolean onTop, int tick, long deadline) {
		if (search == null) {
			ground = new WorldGround(player);
			search = newSearch(player);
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
				stands = Clicks.isFloating(player.level(), cell.pos) ? List.<Stand>of().iterator() : standsNear(cell, layer, onTop);
				standsToSkip = cell.tries;
			}
			if (!stands.hasNext() && (onTop || range < RANGES.length - 1)) {
				farCell = null;
				continue;
			}
			if (!stands.hasNext()) {
				plan.block(farCell, farCell.tries > 0 ? "could not be clicked from any spot tried" : Clicks.whyNot(player.level(), farCell, config.easyPlace.get()));
				farCell = null;
				continue;
			}
			Stand stand = stands.next();
			if (click(player, farCell, stand.feet, true) != null) {
				// An earlier walk to this spot did not work out, so try the next one.
				if (standsToSkip-- > 0) {
					continue;
				}
				farCell.tries++;
				stand = new Stand(stand.spot, stand.feet, search.path(stand.spot));
				search = null;
				return stand;
			}
		}
		return null;
	}

	private PathSearch newSearch(LocalPlayer player) {
		return new PathSearch(ground, standsOn(player), player.getY(), config.jump.get(), Walker.canSprint(player),
			config.support.get() == Blocks.AIR || player.getHealth() < HEALTHY ? PathSearch.DROP : DEEP_DROP);
	}

	/** A player who crouches over an edge is above the next block already, but stands on this one. */
	private BlockPos standsOn(LocalPlayer player) {
		BlockPos feet = player.blockPosition();
		return BlockPos.betweenClosedStream(feet.offset(-1, 0, -1), feet.offset(1, 0, 1)).map(BlockPos::immutable)
			.filter(pos -> Math.abs(ground.floor(pos.getX(), pos.getY(), pos.getZ()) - player.getY()) < 0.1 && player.getBoundingBox().intersects(new AABB(pos)))
			.min(Comparator.comparingDouble(pos -> pos.distToCenterSqr(player.getX(), pos.getY() + 0.5, player.getZ()))).orElse(feet);
	}

	private void listFar(LocalPlayer player, Layer layer) {
		double reach = RANGES[range] + REACH + 1;
		farCell = null;
		// shortcut: sorts the whole layer, use a spatial index if layers above 100,000 blocks stutter.
		far = layer.cells.stream().filter(cell -> cell.isOpen() && cell.pos.distToCenterSqr(player.position()) < reach * reach)
			.sorted(order(player, 1)).toList().iterator();
	}

	/** The block that the last spot from far is for. */
	Cell farCell() {
		return farCell;
	}

	/** True when the last call to far went through the whole layer. */
	boolean isFarDone() {
		return search == null;
	}

	/** High spots first: a wall can only be continued from its top. The middle of a block comes before its edges. */
	private Iterator<Stand> standsNear(Cell cell, Layer layer, boolean onTop) {
		List<PathSearch.Spot> spots = StreamSupport.stream(BlockPos.betweenClosed(cell.pos.offset(-REACH, -REACH - 1, -REACH), cell.pos.offset(REACH, REACH, REACH)).spliterator(), false)
			.map(search::at).filter(spot -> spot != null && spot.move() != Move.SWIM && (!onTop || isOnTop(spot.floor(), layer)))
			.sorted(Comparator.comparing((PathSearch.Spot spot) -> !isOnTop(spot.floor(), layer)).thenComparing(PathSearch.Spot::cost)).toList();
		return Stream.concat(spots.stream().map(Targets::middle), spots.stream().flatMap(spot -> edges(cell, spot))).iterator();
	}

	private static Stand middle(PathSearch.Spot spot) {
		return new Stand(spot, new Vec3(spot.pos().getX() + 0.5, spot.floor(), spot.pos().getZ() + 0.5), null);
	}

	/** Crouched over an edge, a player can click the side of the block below, and look at others from a new angle. */
	private Stream<Stand> edges(Cell cell, PathSearch.Spot spot) {
		BlockPos pos = spot.pos();
		if (Math.max(Math.abs(cell.pos.getX() - pos.getX()), Math.abs(cell.pos.getZ() - pos.getZ())) > EDGE_REACH) {
			return Stream.empty();
		}
		return Direction.Plane.HORIZONTAL.stream().filter(side -> Double.isNaN(ground.floor(pos.getX() + side.getStepX(), pos.getY(), pos.getZ() + side.getStepZ()))
				&& ground.fits(pos.getX() + side.getStepX(), spot.floor(), pos.getZ() + side.getStepZ()))
			.map(side -> new Stand(spot, middle(spot).feet.add(side.getStepX() * EDGE, 0, side.getStepZ() * EDGE), null));
	}

	static boolean isOnTop(double feet, Layer layer) {
		return feet > layer.y - 0.01;
	}

	/**
	 * Looks for a way to one of the blocks that are left, by placing blocks to climb and to cross holes. Returns the spots for these
	 * blocks, or null: then ask isScaffoldDone.
	 */
	List<BlockPos> scaffold(LocalPlayer player, long deadline) {
		if (hard == null) {
			hard = plan.cells.stream().filter(cell -> cell.blocked != null && cell.helped < SCAFFOLD_TRIES && !Clicks.isFloating(player.level(), cell.pos)).sorted(order(player, 1))
				.limit(SCAFFOLD_CELLS).toList().iterator();
			search = null;
		}
		while (System.nanoTime() < deadline && !isScaffoldDone()) {
			if (search == null) {
				farCell = hard.next();
				farCell.helped++;
				ground = new WorldGround(player);
				search = newSearch(player).towards(farCell.pos, plan::isFree);
				way = null;
			}
			PathSearch.Spot spot = search.isDone() ? null : search.next();
			if (spot != null && way != null && spot.cost() > way.cost() + DETOUR) {
				return found();
			}
			boolean onTop = spot != null && spot.pos().equals(farCell.pos);
			if (spot != null && (onTop || way == null) && spot.move() != Move.SWIM && spot.pos().distSqr(farCell.pos) < SCAFFOLD_REACH * SCAFFOLD_REACH
				&& !PathSearch.placed(spot).isEmpty() && click(player, farCell, middle(spot).feet, true) != null) {
				way = spot;
				if (onTop) {
					return found();
				}
			}
			if (search.isDone()) {
				if (way != null) {
					return found();
				}
				search = null;
			}
		}
		return null;
	}

	private List<BlockPos> found() {
		reset();
		return PathSearch.placed(way);
	}

	boolean isScaffoldDone() {
		return hard != null && !hard.hasNext() && search == null;
	}

	private Click click(LocalPlayer player, Cell cell, Vec3 feet, boolean mayJump) {
		ItemStack held = player.getMainHandItem();
		ItemStack stack = held.is(cell.item) ? held : new ItemStack(cell.item);
		return cell.pos.equals(BlockPos.containing(feet)) && mayJump ? config.jump.get() ? Clicks.findBelow(player, cell, feet, stack) : null
			: Clicks.find(player, cell, feet, stack, config.alwaysShift.get(), config.easyPlace.get());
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
