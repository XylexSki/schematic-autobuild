package dev.autobuild;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The real world as walking ground. Heights are remembered, so use a new one for every search. */
final class WorldGround implements PathSearch.Ground {
	/** The feet of a floating player, above the bottom of the top water block. */
	private static final double FLOAT = 0.5;
	/** Three and a half hearts. */
	private static final int SAFE_FALL = 10;

	private final LocalPlayer player;
	private final Level level;
	private final Long2DoubleOpenHashMap floors = new Long2DoubleOpenHashMap();

	WorldGround(LocalPlayer player) {
		this.player = player;
		level = player.level();
	}

	@Override
	public double floor(int x, int y, int z) {
		long key = BlockPos.asLong(x, y, z);
		if (floors.containsKey(key)) {
			return floors.get(key);
		}
		double floor = measure(new BlockPos(x, y, z));
		floors.put(key, floor);
		return floor;
	}

	private double measure(BlockPos pos) {
		if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4) || level.isOutsideBuildHeight(pos.below())) {
			return Double.NaN;
		}
		VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
		if (shape.isEmpty() && isWater(pos.getX(), pos.getY(), pos.getZ())) {
			return level.getFluidState(pos.above()).isEmpty() && level.getBlockState(pos).getBlock() != Blocks.BUBBLE_COLUMN
				&& fits(pos.getX(), pos.getY() + FLOAT, pos.getZ()) ? pos.getY() + FLOAT : Double.NaN;
		}
		double height = shape.max(Direction.Axis.Y);
		if (shape.isEmpty()) {
			height = level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).max(Direction.Axis.Y) - 1;
		}
		if (!(height >= 0 && height < 1) || isBad(level.getBlockState(pos)) || isBad(level.getBlockState(pos.below())) || !level.getFluidState(pos).isEmpty()
			|| !level.getFluidState(pos.above()).isEmpty() || !fits(pos.getX(), pos.getY() + height, pos.getZ())) {
			return Double.NaN;
		}
		return pos.getY() + height;
	}

	/** Hurts, traps, or gets triggered or trampled by walking on it. */
	private static boolean isBad(BlockState state) {
		Block block = state.getBlock();
		return state.is(BlockTags.FIRE) || block instanceof CampfireBlock || block instanceof BasePressurePlateBlock
			|| block instanceof TripWireBlock || block instanceof FarmBlock || block == Blocks.MAGMA_BLOCK || block == Blocks.CACTUS
			|| block == Blocks.SWEET_BERRY_BUSH || block == Blocks.WITHER_ROSE || block == Blocks.POWDER_SNOW || block == Blocks.COBWEB
			|| block == Blocks.LAVA;
	}

	@Override
	public boolean isWater(int x, int y, int z) {
		return level.getFluidState(new BlockPos(x, y, z)).is(FluidTags.WATER);
	}

	@Override
	public boolean isSafeToFall(int x, int y, int z) {
		for (int depth = 0; depth <= SAFE_FALL + 1; depth++) {
			BlockPos pos = new BlockPos(x, y - depth, z);
			BlockState state = level.getBlockState(pos);
			if (isWater(x, y - depth, z)) {
				return true;
			}
			if (level.isOutsideBuildHeight(pos) || isBad(state)) {
				return false;
			}
			if (!state.getCollisionShape(level, pos).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean fits(int x, double feet, int z) {
		double half = player.getBbWidth() / 2;
		return level.noCollision(player, new AABB(x + 0.5 - half, feet + 0.001, z + 0.5 - half, x + 0.5 + half, feet + 1.8, z + 0.5 + half));
	}
}
