package dev.autobuild;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;

/** Compares blocks with the schematic: what the player decides while placing counts, what neighbours decide does not. */
public final class Fit {
	public enum Status {
		/** Matches the schematic. */
		DONE,
		/** Free space: the block can be placed. */
		EMPTY,
		/** Right block, but it needs more of the same item: a double slab, more candles, more snow. */
		MORE,
		/** Right block, but it needs a right click: repeater delay, comparator mode, open doors. */
		CLICK,
		/** Another block, or the right one facing the wrong way. It is never broken. */
		WRONG
	}

	private static final Set<String> CHOSEN = Set.of("facing", "axis", "half", "type", "face", "hinge", "rotation", "orientation",
		"attachment", "vertical_direction", "hanging", "part");
	private static final Set<String> VIEWED = Set.of("facing", "rotation", "orientation");
	private static final Set<String> FACES = Set.of("up", "down", "north", "south", "east", "west");
	private static final Set<Property<?>> COUNTS = Set.of(BlockStateProperties.LAYERS, BlockStateProperties.CANDLES, BlockStateProperties.EGGS,
		BlockStateProperties.PICKLES, BlockStateProperties.FLOWER_AMOUNT, BlockStateProperties.SEGMENT_AMOUNT);

	private Fit() {
	}

	/** Appears by itself when its other part is placed. */
	public static boolean isSecondHalf(BlockState state) {
		return state.getBlock() instanceof PistonHeadBlock || state.getBlock() instanceof MovingPistonBlock
			|| state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF).orElse(null) == DoubleBlockHalf.UPPER
			|| state.getOptionalValue(BlockStateProperties.BED_PART).orElse(null) == BedPart.HEAD;
	}

	/** False for water, fire, potted plants and other things that one placed item cannot make. */
	public static boolean hasItem(BlockState state) {
		return !(state.getBlock() instanceof LiquidBlock) && state.getBlock().asItem() instanceof BlockItem item && !(item instanceof PlaceOnWaterBlockItem);
	}

	/** True when the direction the player looks in, or the spot they click, changes the result. */
	public static boolean hasDirection(BlockState state) {
		return state.getProperties().stream().anyMatch(property -> CHOSEN.contains(property.getName())) || growsByFace(state.getBlock());
	}

	/** True when the view can change the result, so that easy place can help. Hoppers only follow the clicked face. */
	static boolean turnsWithView(BlockState state) {
		return !(state.getBlock() instanceof HopperBlock) && state.getProperties().stream().anyMatch(property -> VIEWED.contains(property.getName()));
	}

	public static Status status(BlockState now, BlockState wanted) {
		if (now.getBlock() != wanted.getBlock()) {
			return now.canBeReplaced() ? Status.EMPTY : Status.WRONG;
		}
		boolean slab = isHalfOfDoubleSlab(now, wanted);
		if (!slab && !sameChoices(now, wanted)) {
			return Status.WRONG;
		}
		int missing = itemsMissing(now, wanted);
		if (missing != 0) {
			return missing > 0 ? Status.MORE : Status.WRONG;
		}
		return clickChanges(now, wanted) ? Status.CLICK : Status.DONE;
	}

	/** Items still needed to turn now into wanted. Negative when there is already too much. */
	public static int itemsMissing(BlockState now, BlockState wanted) {
		boolean started = now.getBlock() == wanted.getBlock();
		if (wanted.getOptionalValue(BlockStateProperties.SLAB_TYPE).orElse(null) == SlabType.DOUBLE) {
			return !started ? 2 : now.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE ? 0 : 1;
		}
		for (Property<?> property : COUNTS) {
			if (wanted.hasProperty(property)) {
				IntegerProperty count = (IntegerProperty) property;
				return wanted.getValue(count) - (started ? now.getValue(count) : 0);
			}
		}
		if (growsByFace(wanted.getBlock())) {
			int missing = 0;
			for (Property<?> property : wanted.getProperties()) {
				if (FACES.contains(property.getName())) {
					boolean want = (Boolean) wanted.getValue(property);
					boolean have = started && (Boolean) now.getValue(property);
					if (have && !want) {
						return -1;
					}
					missing += want && !have ? 1 : 0;
				}
			}
			return missing;
		}
		return started ? 0 : 1;
	}

	/** Whether result, the block that one more click would give, is the right next step from now towards wanted. */
	public static boolean isStep(BlockState now, BlockState wanted, BlockState result, boolean chestPartnerPlaced) {
		if (result.getBlock() != wanted.getBlock()) {
			return false;
		}
		boolean firstChest = wanted.getBlock() instanceof ChestBlock && !chestPartnerPlaced
			&& result.getValue(ChestBlock.TYPE) == ChestType.SINGLE && result.getValue(ChestBlock.FACING) == wanted.getValue(ChestBlock.FACING);
		if (!firstChest && !isHalfOfDoubleSlab(result, wanted) && !sameChoices(result, wanted)) {
			return false;
		}
		int left = itemsMissing(result, wanted);
		return left >= 0 && left < itemsMissing(now, wanted);
	}

	public static boolean isChestPartnerPlaced(Level level, BlockPos pos, BlockState wanted) {
		return wanted.getBlock() instanceof ChestBlock && level.getBlockState(pos.relative(ChestBlock.getConnectedDirection(wanted))).is(wanted.getBlock());
	}

	/** A chest waiting for its other half is right so far. */
	public static boolean isLoneHalfChest(BlockState now, BlockState wanted) {
		return wanted.getBlock() instanceof ChestBlock && now.getBlock() == wanted.getBlock() && wanted.getValue(ChestBlock.TYPE) != ChestType.SINGLE
			&& now.getValue(ChestBlock.TYPE) == ChestType.SINGLE && now.getValue(ChestBlock.FACING) == wanted.getValue(ChestBlock.FACING);
	}

	private static boolean isHalfOfDoubleSlab(BlockState now, BlockState wanted) {
		return wanted.getOptionalValue(BlockStateProperties.SLAB_TYPE).orElse(null) == SlabType.DOUBLE
			&& now.getValue(BlockStateProperties.SLAB_TYPE) != SlabType.DOUBLE;
	}

	private static boolean sameChoices(BlockState a, BlockState b) {
		for (Property<?> property : a.getProperties()) {
			if (CHOSEN.contains(property.getName()) && !a.getValue(property).equals(b.getValue(property))) {
				return false;
			}
		}
		return true;
	}

	private static boolean growsByFace(Block block) {
		return block instanceof VineBlock || block instanceof MultifaceBlock;
	}

	private static boolean clickChanges(BlockState now, BlockState wanted) {
		return differs(now, wanted, BlockStateProperties.DELAY) || differs(now, wanted, BlockStateProperties.MODE_COMPARATOR)
			|| differs(now, wanted, BlockStateProperties.INVERTED)
			// Redstone holds a powered door open or shut, so clicking it would never end.
			|| opensByHand(now.getBlock()) && !now.getValue(BlockStateProperties.POWERED) && !wanted.getValue(BlockStateProperties.POWERED)
				&& differs(now, wanted, BlockStateProperties.OPEN);
	}

	private static boolean differs(BlockState a, BlockState b, Property<?> property) {
		return a.hasProperty(property) && !a.getValue(property).equals(b.getValue(property));
	}

	private static boolean opensByHand(Block block) {
		return block instanceof DoorBlock door && door.type().canOpenByHand()
			|| block instanceof TrapDoorBlock trapDoor && trapDoor.getType().canOpenByHand()
			|| block instanceof FenceGateBlock;
	}
}
