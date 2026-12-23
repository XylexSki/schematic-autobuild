package dev.autobuild;

import dev.autobuild.Fit.Status;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.PositionUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** The blocks of one Litematica placement, and how far each of them is. */
public final class Plan {
	public static final class Cell {
		public final BlockPos pos;
		public BlockState wanted;
		public Item item;
		private Layer layer;
		/** Null while its chunk is not loaded. */
		public Status status;
		/** Why it cannot be placed for now, or null. */
		public String blocked;
		public int tries;
		public int skipUntil;
		/** How often placing blocks to get to it was tried. */
		public int helped;
		private int need;
		private boolean left = true;
		private boolean open;

		Cell(BlockPos pos, BlockState wanted) {
			this.pos = pos;
			this.wanted = wanted;
			item = wanted.getBlock().asItem();
		}

		public boolean isOpen() {
			return open;
		}

		public Layer layer() {
			return layer;
		}
	}

	public static final class Layer {
		public final int y;
		public final List<Cell> cells = new ArrayList<>();
		private int open;

		Layer(int y) {
			this.y = y;
		}

		public int open() {
			return open;
		}
	}

	private record Part(LitematicaBlockStateContainer blocks, Vec3i size, BlockPos corner, BlockPos origin, SubRegionPlacement region) {
	}

	/** shortcut: finds ground up to about 12 blocks to the side, farther only straight down. Raise it for wider gaps. */
	private static final int SUPPORT_SEARCH = 4000;

	public final SchematicPlacement placement;
	public final List<Cell> cells = new ArrayList<>();
	/** Blocks no item can place directly, such as water. */
	public final Reference2IntOpenHashMap<Block> byHand = new Reference2IntOpenHashMap<>();
	/** Items for the blocks that are still missing. */
	public final Reference2IntOpenHashMap<Item> needed = new Reference2IntOpenHashMap<>();
	private final Long2ObjectOpenHashMap<Cell> byPos = new Long2ObjectOpenHashMap<>();
	/** Spots that the schematic uses but this build leaves alone. */
	private final LongOpenHashSet reserved = new LongOpenHashSet();
	private final List<Cell> supports = new ArrayList<>();
	private final TreeMap<Integer, Layer> layers = new TreeMap<>();
	private final Level level;
	private final Object signature;
	private final List<Part> parts = new ArrayList<>();
	private final int firstY;
	private final int bottom;
	/** Counted from the bottom, which is 1. */
	public final int firstLayer;
	public final int layerCount;
	private final BlockPos center;
	private int part;
	private int index;
	private int cursor;
	private boolean scanned;
	private int left;
	private int wrong;
	private int outside;

	/** Leaves everything below firstY alone. Throws IllegalStateException with a message for the player when there is nothing to build. */
	public Plan(SchematicPlacement placement, Level level, int firstY) {
		this.placement = placement;
		this.level = level;
		signature = signature(placement);
		bottom = boxes(placement).stream().mapToInt(BoundingBox::minY).min()
			.orElseThrow(() -> new IllegalStateException("This schematic has no enabled regions"));
		int top = boxes(placement).stream().mapToInt(BoundingBox::maxY).max().orElse(bottom);
		this.firstY = firstY;
		firstLayer = layerAt(firstY);
		layerCount = top - bottom + 1;
		center = BoundingBox.encapsulatingBoxes(boxes(placement)).orElseThrow().getCenter();
		LitematicaSchematic schematic = placement.getSchematic();
		for (Map.Entry<String, SubRegionPlacement> entry : placement.getEnabledRelativeSubRegionPlacements().entrySet()) {
			LitematicaBlockStateContainer blocks = schematic.getSubRegionContainer(entry.getKey());
			Vec3i size = schematic.getAreaSizeAsVec3i(entry.getKey());
			if (blocks == null || size == null) {
				throw new IllegalStateException("Region \"" + entry.getKey() + "\" of this schematic has no block data. Load the file again");
			}
			BlockPos pos = entry.getValue().getPos();
			BlockPos corner = PositionUtils.getMinCorner(BlockPos.ZERO, PositionUtils.getRelativeEndPositionFromAreaSize(size));
			BlockPos origin = PositionUtils.getTransformedBlockPos(pos, placement.getMirror(), placement.getRotation()).offset(placement.getOrigin());
			parts.add(new Part(blocks, blocks.getSize(), corner, origin, entry.getValue()));
		}
	}

	/** Counted from the bottom, which is 1. */
	public int layerAt(int y) {
		return Math.max(1, y - bottom + 1);
	}

	/** Enabled placements that contain the player's feet or, when there are none, the block below them. */
	public static List<SchematicPlacement> placementsAt(BlockPos feet) {
		List<SchematicPlacement> inside = containing(feet);
		return inside.isEmpty() ? containing(feet.below()) : inside;
	}

	private static List<SchematicPlacement> containing(BlockPos pos) {
		return DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().stream()
			.filter(placement -> boxes(placement).stream().anyMatch(box -> box.isInside(pos))).toList();
	}

	private static List<BoundingBox> boxes(SchematicPlacement placement) {
		return placement.getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.PLACEMENT_ENABLED).values().stream()
			.map(box -> BoundingBox.fromCorners(box.getPos1(), box.getPos2())).toList();
	}

	private static Object signature(SchematicPlacement placement) {
		List<Object> regions = new ArrayList<>();
		placement.getEnabledRelativeSubRegionPlacements().forEach((name, region) ->
			regions.add(List.of(name, region.getPos(), region.getRotation(), region.getMirror())));
		return List.of(placement.getOrigin(), placement.getRotation(), placement.getMirror(), regions);
	}

	public boolean isGone() {
		return !placement.isEnabled() || !DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().contains(placement);
	}

	/** The player moved, turned or edited the placement in Litematica. */
	public boolean isChanged() {
		return !Objects.equals(signature, signature(placement));
	}

	/** Reads the schematic, then keeps comparing it with the world, until the deadline. */
	public void work(long deadline) {
		while (part < parts.size()) {
			Part current = parts.get(part);
			int total = current.size.getX() * current.size.getY() * current.size.getZ();
			while (index < total) {
				read(current, index++);
				if ((index & 255) == 0 && System.nanoTime() > deadline) {
					return;
				}
			}
			part++;
			index = 0;
		}
		for (int i = 0; i < cells.size(); i++) {
			refresh(cells.get(cursor));
			cursor = (cursor + 1) % cells.size();
			scanned |= cursor == 0;
			if ((i & 63) == 63 && System.nanoTime() > deadline) {
				return;
			}
		}
	}

	/** True once every block was read and compared at least once. */
	public boolean isReady() {
		return part == parts.size() && (scanned || cells.isEmpty());
	}

	private void read(Part p, int i) {
		int x = i % p.size.getX();
		int z = i / p.size.getX() % p.size.getZ();
		int y = i / p.size.getX() / p.size.getZ();
		BlockState state = p.blocks.get(x, y, z);
		if (state.isAir() || state.is(Blocks.STRUCTURE_VOID)) {
			return;
		}
		BlockPos pos = PositionUtils.getTransformedPlacementPosition(p.corner.offset(x, y, z), placement, p.region).offset(p.origin);
		if (pos.getY() < firstY) {
			reserved.add(pos.asLong());
			return;
		}
		state = transform(state, p.region);
		if (Fit.isSecondHalf(state)) {
			return;
		}
		if (!Fit.hasItem(state)) {
			byHand.addTo(state.getBlock(), 1);
			reserved.add(pos.asLong());
			return;
		}
		if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) {
			outside++;
			return;
		}
		add(pos, state);
	}

	private void add(BlockPos pos, BlockState state) {
		Cell cell = new Cell(pos, state);
		if (byPos.putIfAbsent(pos.asLong(), cell) == null) {
			cells.add(cell);
			// Doors come last, or the builder would lock itself in.
			boolean door = state.getBlock() instanceof DoorBlock || state.getBlock() instanceof FenceGateBlock;
			cell.layer = layers.computeIfAbsent(door ? Integer.MAX_VALUE : pos.getY(), Layer::new);
			cell.layer.cells.add(cell);
			left++;
		}
	}

	/** Same order as Litematica's own paste code. */
	private BlockState transform(BlockState state, SubRegionPlacement region) {
		Mirror mirror = region.getMirror();
		if (mirror != Mirror.NONE && (placement.getRotation() == Rotation.CLOCKWISE_90 || placement.getRotation() == Rotation.COUNTERCLOCKWISE_90)) {
			mirror = mirror == Mirror.FRONT_BACK ? Mirror.LEFT_RIGHT : Mirror.FRONT_BACK;
		}
		return state.mirror(placement.getMirror()).mirror(mirror).rotate(placement.getRotation().getRotated(region.getRotation()));
	}

	public Cell at(BlockPos pos) {
		return byPos.get(pos.asLong());
	}

	/** Compares one block with the world. A change gives its neighbours a new chance. */
	public void refresh(Cell cell) {
		Status status = null;
		int need = 0;
		if (level.hasChunk(cell.pos.getX() >> 4, cell.pos.getZ() >> 4)) {
			BlockState now = level.getBlockState(cell.pos);
			status = Fit.status(now, cell.wanted);
			if (status == Status.WRONG && Fit.isLoneHalfChest(now, cell.wanted) && !Fit.isChestPartnerPlaced(level, cell.pos, cell.wanted)) {
				status = Status.DONE;
			}
			need = status == Status.EMPTY || status == Status.MORE ? Fit.itemsMissing(now, cell.wanted) : 0;
		}
		needed.addTo(cell.item, need - cell.need);
		cell.need = need;
		if (status != cell.status) {
			wrong += (status == Status.WRONG ? 1 : 0) - (cell.status == Status.WRONG ? 1 : 0);
			boolean isLeft = status != Status.DONE && status != Status.WRONG;
			left += (isLeft ? 1 : 0) - (cell.left ? 1 : 0);
			cell.left = isLeft;
			cell.status = status;
			block(cell, null);
			for (Direction direction : Direction.values()) {
				Cell neighbour = at(cell.pos.relative(direction));
				if (neighbour != null) {
					block(neighbour, null);
				}
			}
		}
	}

	public void block(Cell cell, String reason) {
		cell.blocked = reason;
		if (reason == null) {
			cell.tries = 0;
		}
		boolean open = reason == null && cell.status != null && cell.left;
		if (open != cell.open) {
			cell.open = open;
			cell.layer.open += open ? 1 : -1;
		}
	}

	/** Builds the next blocks that need this item from another block. */
	public void swap(Item from, Block to, int count) {
		for (Cell cell : cells) {
			if (count > 0 && cell.item == from && cell.status == Status.EMPTY) {
				count -= cell.need;
				needed.addTo(from, -cell.need);
				cell.need = 0;
				cell.wanted = to.withPropertiesOf(cell.wanted);
				cell.item = to.asItem();
				refresh(cell);
			}
		}
	}

	/** The first item, in building order, that these counts do not cover. Null when nothing is missing. */
	public Item firstMissing(ToIntFunction<Item> count, Predicate<Item> mayAsk) {
		Reference2IntOpenHashMap<Item> left = new Reference2IntOpenHashMap<>();
		for (Layer layer : layers.values()) {
			for (Cell cell : layer.cells) {
				if (cell.need > 0) {
					int rest = left.computeIfAbsent(cell.item, count) - cell.need;
					left.put(cell.item, rest);
					if (rest < 0 && mayAsk.test(cell.item)) {
						return cell.item;
					}
				}
			}
		}
		return null;
	}

	/** Inventory slots for everything that these counts do not cover. */
	public int stacksMissing(ToIntFunction<Item> count) {
		return needed.reference2IntEntrySet().stream()
			.mapToInt(entry -> Math.ceilDiv(Math.max(0, entry.getIntValue() - count.applyAsInt(entry.getKey())), entry.getKey().getDefaultMaxStackSize())).sum();
	}

	/** How many of this item the build may still need, or everything while a part of it is not loaded. */
	public int stillNeeded(Item item) {
		return cells.stream().anyMatch(cell -> cell.status == null && cell.item == item) ? Integer.MAX_VALUE : needed.getInt(item);
	}

	// ---- supports ----

	/** False when the schematic uses this spot, or something is there. */
	public boolean isFree(BlockPos pos) {
		return at(pos) == null && !reserved.contains(pos.asLong()) && !level.isOutsideBuildHeight(pos) && level.getWorldBorder().isWithinBounds(pos)
			&& level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4) && level.getBlockState(pos).canBeReplaced();
	}

	/** When the last ones did not work out, more would not either. */
	public boolean areSupportsDone() {
		return supports.stream().allMatch(cell -> cell.status == Status.DONE);
	}

	public void addSupports(Collection<BlockPos> spots, BlockState support) {
		for (BlockPos pos : spots) {
			add(pos, support);
			refresh(at(pos));
			supports.add(at(pos));
		}
	}

	/**
	 * Plans support blocks for what would hang in the air: one row for each group of connected blocks, and a block below sand and
	 * gravel. Blocks that the build reaches from another side get none. False when it adds nothing.
	 */
	public boolean addSupports(BlockState support) {
		if (!areSupportsDone()) {
			return false;
		}
		int before = supports.size();
		addSupports(cells.stream().filter(cell -> cell.status == Status.EMPTY && cell.wanted.getBlock() instanceof FallingBlock)
			.map(cell -> cell.pos.below()).filter(pos -> isFree(pos) && FallingBlock.isFree(level.getBlockState(pos))).toList(), support);
		LongOpenHashSet held = new LongOpenHashSet();
		for (Cell cell : cells) {
			if (cell.status != Status.EMPTY || Clicks.isHeld(level, cell.pos)) {
				connect(cell, held, true);
			}
		}
		for (Layer layer : layers.values().stream().toList()) {
			for (Cell cell : layer.cells.stream().toList()) {
				if (!held.contains(cell.pos.asLong())) {
					// Layers go upwards, so this is the lowest layer of its group.
					List<Cell> group = connect(cell, new LongOpenHashSet(), false);
					List<BlockPos> row = rowTo(group.stream().filter(other -> other.layer == layer).map(other -> other.pos).toList(), held);
					addSupports(row, support);
					group.forEach(other -> held.add(other.pos.asLong()));
					row.forEach(pos -> held.add(pos.asLong()));
				}
			}
		}
		return supports.size() > before;
	}

	/** All blocks that connect to this one. With onlyBuildable, not through blocks that turned out to be impossible. */
	private List<Cell> connect(Cell start, LongOpenHashSet seen, boolean onlyBuildable) {
		List<Cell> group = new ArrayList<>();
		Deque<Cell> open = new ArrayDeque<>();
		if (seen.add(start.pos.asLong())) {
			open.add(start);
		}
		while (!open.isEmpty()) {
			Cell cell = open.removeFirst();
			group.add(cell);
			if (onlyBuildable && cell.blocked != null) {
				continue;
			}
			for (Direction direction : Direction.values()) {
				Cell side = at(cell.pos.relative(direction));
				if (side != null && seen.add(side.pos.asLong())) {
					open.add(side);
				}
			}
		}
		return group;
	}

	/** The shortest way from one of these blocks through free space to something solid, straight down when possible. */
	private List<BlockPos> rowTo(List<BlockPos> goals, LongOpenHashSet held) {
		Map<BlockPos, BlockPos> from = new HashMap<>();
		Deque<BlockPos> open = new ArrayDeque<>(goals);
		goals.forEach(goal -> from.put(goal, goal));
		while (!open.isEmpty() && from.size() < goals.size() + SUPPORT_SEARCH) {
			BlockPos pos = open.removeFirst();
			if (from.get(pos) != pos && (Clicks.isHeld(level, pos) || isBesidePlanned(pos, held))) {
				List<BlockPos> row = new ArrayList<>();
				for (BlockPos step = pos; from.get(step) != step; step = from.get(step)) {
					row.add(step);
				}
				return row;
			}
			for (Direction direction : Direction.values()) {
				BlockPos side = pos.relative(direction);
				if (isFree(side) && from.putIfAbsent(side, pos) == null) {
					open.add(side);
				}
			}
		}
		return goals.stream().map(this::column).filter(row -> !row.isEmpty()).min(Comparator.comparingInt(List::size)).orElse(List.of());
	}

	/** Next to a full block that is built before, or at the same time. */
	private boolean isBesidePlanned(BlockPos pos, LongOpenHashSet held) {
		return Arrays.stream(Direction.values()).filter(direction -> direction != Direction.UP).map(pos::relative).map(this::at)
			.anyMatch(cell -> cell != null && cell.blocked == null && held.contains(cell.pos.asLong()) && Block.isShapeFullBlock(cell.wanted.getShape(level, cell.pos)));
	}

	private List<BlockPos> column(BlockPos goal) {
		List<BlockPos> row = new ArrayList<>();
		for (BlockPos pos = goal.below(); isFree(pos); pos = pos.below()) {
			row.add(pos);
			if (Clicks.isHeld(level, pos)) {
				return row;
			}
		}
		return List.of();
	}

	public long supports() {
		return supports.stream().filter(cell -> cell.status == Status.DONE).count();
	}

	public void unblockAll() {
		cells.forEach(cell -> block(cell, null));
	}

	/** The lowest layer with something to do, or null. */
	public Layer lowestOpen() {
		for (Layer layer : layers.values()) {
			if (layer.open > 0) {
				return layer;
			}
		}
		return null;
	}

	public boolean isAnyOpenAbove(Layer layer) {
		return layers.tailMap(layer.y, false).values().stream().anyMatch(above -> above.open > 0);
	}

	public BlockPos center() {
		return center;
	}

	public int left() {
		return left;
	}

	public int wrong() {
		return wrong;
	}

	public int outside() {
		return outside;
	}
}
