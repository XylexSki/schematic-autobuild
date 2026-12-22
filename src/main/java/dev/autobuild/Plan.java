package dev.autobuild;

import dev.autobuild.Fit.Status;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.PositionUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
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

	/** shortcut: finds ground up to about 12 blocks away, raise it for schematics that float higher. */
	private static final int SUPPORT_SEARCH = 4000;

	public final SchematicPlacement placement;
	public final List<Cell> cells = new ArrayList<>();
	/** Blocks no item can place directly, such as water. */
	public final Reference2IntOpenHashMap<Block> byHand = new Reference2IntOpenHashMap<>();
	/** Items for the blocks that are still missing. */
	public final Reference2IntOpenHashMap<Item> needed = new Reference2IntOpenHashMap<>();
	private final Long2ObjectOpenHashMap<Cell> byPos = new Long2ObjectOpenHashMap<>();
	private final List<Cell> supports = new ArrayList<>();
	private final TreeMap<Integer, Layer> layers = new TreeMap<>();
	private final Level level;
	private final Object signature;
	private final List<Part> parts = new ArrayList<>();
	private final int firstY;
	private final BlockPos center;
	private int part;
	private int index;
	private int cursor;
	private boolean scanned;
	private int left;
	private int wrong;
	private int outside;

	/** Throws IllegalStateException with a message for the player when there is nothing to build. */
	public Plan(SchematicPlacement placement, Level level, int startLayer) {
		this.placement = placement;
		this.level = level;
		signature = signature(placement);
		int bottom = boxes(placement).stream().mapToInt(BoundingBox::minY).min()
			.orElseThrow(() -> new IllegalStateException("This schematic has no enabled regions"));
		int top = boxes(placement).stream().mapToInt(BoundingBox::maxY).max().orElse(bottom);
		firstY = bottom + startLayer - 1;
		center = BoundingBox.encapsulatingBoxes(boxes(placement)).orElseThrow().getCenter();
		if (firstY > top) {
			throw new IllegalStateException("Starting layer " + startLayer + " is above the schematic. It has " + (top - bottom + 1) + " layers");
		}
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
			return;
		}
		state = transform(state, p.region);
		if (Fit.isSecondHalf(state)) {
			return;
		}
		if (!Fit.hasItem(state)) {
			byHand.addTo(state.getBlock(), 1);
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
			if (status == Status.WRONG && Fit.isLoneHalfChest(now, cell.wanted) && !isChestPartnerPlaced(cell)) {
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

	public boolean isChestPartnerPlaced(Cell cell) {
		return cell.wanted.getBlock() instanceof ChestBlock
			&& level.getBlockState(cell.pos.relative(ChestBlock.getConnectedDirection(cell.wanted))).is(cell.wanted.getBlock());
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

	/** Adds a row of support blocks from solid ground to the lowest block that has nothing to click on. False when there is none. */
	public boolean addSupports(BlockState support) {
		if (supports.stream().anyMatch(cell -> cell.status != Status.DONE)) {
			// The last row did not work out, so another one would not either.
			return false;
		}
		for (Layer layer : layers.values()) {
			for (Cell cell : layer.cells) {
				if (cell.status == Status.EMPTY && Clicks.isAlone(level, cell.pos)) {
					List<BlockPos> row = rowTo(cell.pos);
					if (!row.isEmpty()) {
						row.forEach(pos -> {
							add(pos, support);
							refresh(at(pos));
							supports.add(at(pos));
						});
						return true;
					}
				}
			}
		}
		return false;
	}

	/** The shortest way through free space that the schematic does not use, straight down when possible. */
	private List<BlockPos> rowTo(BlockPos goal) {
		Map<BlockPos, BlockPos> from = new HashMap<>();
		Deque<BlockPos> open = new ArrayDeque<>(List.of(goal));
		from.put(goal, goal);
		while (!open.isEmpty() && from.size() < SUPPORT_SEARCH) {
			BlockPos pos = open.removeFirst();
			if (pos != goal && !Clicks.isAlone(level, pos)) {
				List<BlockPos> row = new ArrayList<>();
				for (BlockPos step = pos; step != goal; step = from.get(step)) {
					row.add(step);
				}
				return row;
			}
			for (Direction direction : Direction.values()) {
				BlockPos side = pos.relative(direction);
				if (at(side) == null && !level.isOutsideBuildHeight(side) && level.hasChunk(side.getX() >> 4, side.getZ() >> 4)
					&& level.getBlockState(side).canBeReplaced() && from.putIfAbsent(side, pos) == null) {
					open.add(side);
				}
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
