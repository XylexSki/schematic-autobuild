package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Config.Mode;
import dev.autobuild.Config.Order;
import dev.autobuild.PathSearch.Move;
import dev.autobuild.Plan.Cell;
import dev.autobuild.Plan.Layer;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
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
	/** Path costs: close by, then without a drop the player cannot jump back up, then everything. */
	private static final double[] RANGES = {8, PathSearch.NO_WAY_BACK, Double.MAX_VALUE};
	/** shortcut: after this many searches without a way, the rest of the far blocks count as blocked until something new is built. */
	private static final int FAR_TRIES = 5;
	/** How much farther to go for each open block around. A block with few of them comes first, so nothing is left behind to come back for. */
	private static final double CROWD = 0.2;
	/** How much stopping counts, in blocks of walking. More of it goes farther into the middle of a group. */
	private static final double STOP = 8;
	/** Turning the camera this far counts as much as a block of distance. */
	private static final double TURN = 45;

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
	/** Blocks that are farther away than the search got. */
	private final List<Cell> beyond = new ArrayList<>();
	/** The one of them that the search goes towards, or null. */
	private Cell goal;
	private int farTries;
	/** The last layer it looked for a spot for. With Farthest first, only the first walk of a layer goes to its far end. */
	private Layer begun;
	private boolean toFarEnd;
	private final Long2IntOpenHashMap crowds = new Long2IntOpenHashMap();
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
				// Farthest first, so close blocks do not hide the ones behind them, and round in a circle instead of back and forth.
				.sorted(order(player, cell -> turn(player, cell) / TURN - distance(player, cell))).toList().iterator();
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

	/** Whether to look for a first spot to build this layer from. Not when all of it is in reach from here. */
	boolean needsStart(LocalPlayer player, Layer layer) {
		return begun != layer && layer.cells.stream().anyMatch(cell -> cell.isOpen() && !cell.pos.closerToCenterThan(player.getEyePosition(), player.blockInteractionRange()));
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
			// shortcut: the far end is the farthest block that one search gets to, about 50 blocks. Go towards it if wider floors need that.
			toFarEnd = config.blockOrder.get() == Order.FARTHEST && !onTop && layer != begun;
			range = toFarEnd ? RANGES.length - 1 : 0;
			beyond.clear();
			goal = null;
			farTries = 0;
			crowds.clear();
			listFar(player, layer);
		}
		while (search.work(deadline, RANGES[range]) && System.nanoTime() < deadline) {
			if (farCell == null) {
				if (!far.hasNext() && range < RANGES.length - 1) {
					range++;
					listFar(player, layer);
					continue;
				}
				if (!far.hasNext() && !beyond.isEmpty()) {
					goal = beyond.getFirst();
					farTries++;
					search = newSearch(player).towards(goal.pos, null);
					far = List.copyOf(beyond).iterator();
					beyond.clear();
					continue;
				}
				if (!far.hasNext()) {
					search = null;
					begun = onTop ? begun : layer;
					return null;
				}
				Cell cell = far.next();
				plan.refresh(cell);
				if (!cell.isOpen() || cell.skipUntil > tick || !hasItem.test(cell)) {
					continue;
				}
				farCell = cell;
				stands = Clicks.isFloating(player.level(), cell.pos) ? List.<Stand>of().iterator() : standsNear(player, cell, layer, onTop);
				standsToSkip = cell.tries;
			}
			if (!stands.hasNext() && (onTop || toFarEnd || range < RANGES.length - 1)) {
				farCell = null;
				continue;
			}
			if (!stands.hasNext() && farTries < FAR_TRIES && (goal == null ? isBeyond(player, farCell) : farCell != goal)) {
				beyond.add(farCell);
				farCell = null;
				continue;
			}
			if (!stands.hasNext() && isUpright(farCell) && !Clicks.isFloating(player.level(), farCell.pos)) {
				// The next search takes any way to place it.
				farCell.mayCrouch = true;
				farCell.tries = 0;
				farCell = null;
				continue;
			}
			if (!stands.hasNext()) {
				plan.block(farCell, farCell.tries > 0 ? "could not be clicked from any spot tried" : Clicks.whyNot(player.level(), farCell, mayTurn()));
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
				// The way up is a good first spot already, but not the far end.
				begun = onTop && config.blockOrder.get() == Order.FARTHEST ? begun : layer;
				return stand;
			}
		}
		return null;
	}

	private boolean isBeyond(LocalPlayer player, Cell cell) {
		return !Clicks.isFloating(player.level(), cell.pos) && distance(player, cell) + REACH + 1 > search.reached();
	}

	private PathSearch newSearch(LocalPlayer player) {
		BlockPos start = standsOn(player);
		double floor = ground.floor(start.getX(), start.getY(), start.getZ());
		return new PathSearch(ground, start, Double.isNaN(floor) ? player.getY() : floor, config.jump.get(), Walker.canSprint(player),
			config.support.get() == Blocks.AIR || player.getHealth() < HEALTHY ? PathSearch.DROP : DEEP_DROP);
	}

	/** A player who crouches over an edge is above the next block already, but stands on this one. From the low half of a stair the way starts on its top. */
	private BlockPos standsOn(LocalPlayer player) {
		BlockPos feet = player.blockPosition();
		ToDoubleFunction<BlockPos> rise = pos -> Math.abs(ground.floor(pos.getX(), pos.getY(), pos.getZ()) - player.getY());
		return BlockPos.betweenClosedStream(feet.offset(-1, 0, -1), feet.offset(1, 1, 1)).map(BlockPos::immutable)
			.filter(pos -> rise.applyAsDouble(pos) <= PathSearch.STEP && player.getBoundingBox().intersects(new AABB(pos)))
			.min(Comparator.comparing((BlockPos pos) -> rise.applyAsDouble(pos) >= 0.1).thenComparingDouble(pos -> pos.distToCenterSqr(player.getX(), pos.getY() + 0.5, player.getZ()))).orElse(feet);
	}

	private void listFar(LocalPlayer player, Layer layer) {
		double reach = RANGES[range] + REACH + 1;
		farCell = null;
		// shortcut: sorts the whole layer, use a spatial index if layers above 100,000 blocks stutter. For the same reason it counts the crowd only for close blocks.
		far = layer.cells.stream().filter(cell -> cell.isOpen() && cell.pos.distToCenterSqr(player.position()) < reach * reach)
			.sorted(order(player, cell -> toFarEnd ? -distance(player, cell) : distance(player, cell) + (range == 0 ? CROWD * crowd(player, cell.pos, layer) : 0))).toList().iterator();
	}

	private static double distance(LocalPlayer player, Cell cell) {
		return Math.sqrt(cell.pos.distToCenterSqr(player.position()));
	}

	/** Degrees between the way the player looks and this block. */
	private static double turn(LocalPlayer player, Cell cell) {
		return Math.abs(Mth.wrapDegrees(Clicks.yaw(Vec3.atCenterOf(cell.pos).subtract(player.position())) - player.getYRot()));
	}

	/** How many blocks of the layer a player who stands here can reach and has the items for. */
	private int crowd(LocalPlayer player, BlockPos feet, Layer layer) {
		BlockPos middle = feet.atY(layer.y);
		Vec3 eye = Vec3.atBottomCenterOf(feet).add(0, player.getEyeHeight(Pose.STANDING), 0);
		return crowds.computeIfAbsent(feet.asLong(), key -> (int) BlockPos.betweenClosedStream(middle.offset(-REACH, 0, -REACH), middle.offset(REACH, 0, REACH))
			.filter(pos -> pos.closerToCenterThan(eye, player.blockInteractionRange())).map(plan::at).filter(cell -> cell != null && cell.isOpen() && hasItem.test(cell)).count());
	}

	/** The block that the last spot from far is for. */
	Cell farCell() {
		return farCell;
	}

	/** True when the last call to far went through the whole layer. */
	boolean isFarDone() {
		return search == null;
	}

	/**
	 * High spots first: a wall can only be continued from its top. Then the most blocks in reach for the time it takes to get there, which is in the
	 * middle of a group. The middle of a block comes before its edges.
	 */
	private Iterator<Stand> standsNear(LocalPlayer player, Cell cell, Layer layer, boolean onTop) {
		List<PathSearch.Spot> spots = StreamSupport.stream(BlockPos.betweenClosed(cell.pos.offset(-REACH, -REACH - 1, -REACH), cell.pos.offset(REACH, REACH, REACH)).spliterator(), false)
			.map(search::at).filter(spot -> spot != null && spot.move() != Move.SWIM && (!onTop || isOnTop(spot.floor(), layer)))
			.sorted(Comparator.comparing((PathSearch.Spot spot) -> !isOnTop(spot.floor(), layer)).thenComparingDouble(spot -> -(1 + crowd(player, spot.pos(), layer)) / (spot.cost() + STOP))).toList();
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
			hard = plan.cells.stream().filter(cell -> cell.blocked != null && cell.helped < SCAFFOLD_TRIES && !Clicks.isFloating(player.level(), cell.pos)).sorted(order(player, cell -> distance(player, cell)))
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
			: Clicks.find(player, cell, feet, stack, config.alwaysShift.get() && !(config.stability.get() && Builder.isFacing(cell)), mayTurn(), isUpright(cell));
	}

	/** Placement stability: the player must not crouch for this block. Only a player who crouches can put a chest next to another one without joining them. */
	private boolean isUpright(Cell cell) {
		return config.stability.get() && config.mode.get() == Mode.AUTO && Builder.isFacing(cell) && !cell.mayCrouch && !(cell.wanted.getBlock() instanceof ChestBlock);
	}

	private boolean mayTurn() {
		return config.easyPlace.get() || config.withoutEasyPlace.get();
	}

	/** Lowest first, then the own slice, then redstone sources last, then the lowest rank. */
	private Comparator<Cell> order(LocalPlayer player, ToDoubleFunction<Cell> rank) {
		Comparator<Cell> order = Comparator.comparingInt(cell -> cell.pos.getY());
		Team team = Team.of(player, config, plan);
		if (!team.isAlone()) {
			order = order.thenComparing(cell -> team.owner(cell.pos) != player);
		}
		return order.thenComparing(cell -> cell.wanted.isSignalSource()).thenComparingDouble(rank);
	}
}
