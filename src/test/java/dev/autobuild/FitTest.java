package dev.autobuild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.autobuild.Fit.Status;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class FitTest {
	@BeforeAll
	static void start() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private static BlockState state(String text) {
		try {
			return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
		} catch (CommandSyntaxException e) {
			throw new IllegalArgumentException(text, e);
		}
	}

	@Test
	void comparesWithTheWorld() {
		"""
			air | stone | EMPTY
			short_grass | stone | EMPTY
			dirt | stone | WRONG
			piston[facing=up] | piston[facing=up,extended=true] | DONE
			piston[facing=up] | piston[facing=down] | WRONG
			observer[facing=east,powered=true] | observer[facing=east] | DONE
			oak_stairs[shape=inner_left] | oak_stairs[shape=straight] | DONE
			oak_stairs[half=top] | oak_stairs[half=bottom] | WRONG
			oak_fence[north=true] | oak_fence | DONE
			oak_log[axis=x] | oak_log[axis=z] | WRONG
			oak_slab[type=top] | oak_slab[type=double] | MORE
			oak_slab[type=top] | oak_slab[type=bottom] | WRONG
			oak_slab[type=double] | oak_slab[type=bottom] | WRONG
			candle[candles=1] | candle[candles=3] | MORE
			candle[candles=4] | candle[candles=3] | WRONG
			vine[north=true] | vine[north=true,east=true] | MORE
			vine[south=true] | vine[north=true] | WRONG
			repeater[facing=east] | repeater[facing=east,delay=3] | CLICK
			comparator | comparator[mode=subtract] | CLICK
			oak_trapdoor | oak_trapdoor[open=true] | CLICK
			iron_trapdoor | iron_trapdoor[open=true] | DONE
			oak_trapdoor[powered=true] | oak_trapdoor[open=true] | DONE
			wall_torch | torch | WRONG
			""".lines().forEach(line -> {
				String[] row = line.split(" \\| ");
				assertEquals(Status.valueOf(row[2]), Fit.status(state(row[0]), state(row[1])), line);
			});
	}

	@Test
	void onlyStepsTowardsTheGoalCount() {
		assertTrue(Fit.isStep(state("air"), state("oak_slab[type=double]"), state("oak_slab[type=top]"), false));
		assertFalse(Fit.isStep(state("air"), state("oak_slab[type=bottom]"), state("oak_slab[type=top]"), false));
		assertFalse(Fit.isStep(state("air"), state("piston[facing=up]"), state("piston[facing=north]"), false));
		assertTrue(Fit.isStep(state("candle[candles=1]"), state("candle[candles=3]"), state("candle[candles=2]"), false));
		assertFalse(Fit.isStep(state("candle[candles=3]"), state("candle[candles=3]"), state("candle[candles=4]"), false));
		assertFalse(Fit.isStep(state("air"), state("vine[north=true]"), state("vine[east=true]"), false));
	}

	@Test
	void firstHalfOfADoubleChestMayBeSingle() {
		BlockState wanted = state("chest[facing=north,type=left]");
		assertTrue(Fit.isStep(state("air"), wanted, state("chest[facing=north,type=single]"), false));
		assertFalse(Fit.isStep(state("air"), wanted, state("chest[facing=north,type=single]"), true));
		assertFalse(Fit.isStep(state("air"), wanted, state("chest[facing=east,type=single]"), false));
		assertTrue(Fit.isLoneHalfChest(state("chest[facing=north,type=single]"), wanted));
	}

	@Test
	void countsItems() {
		assertEquals(2, Fit.itemsMissing(state("air"), state("oak_slab[type=double]")));
		assertEquals(5, Fit.itemsMissing(state("air"), state("snow[layers=5]")));
		assertEquals(2, Fit.itemsMissing(state("air"), state("vine[north=true,up=true]")));
		assertEquals(1, Fit.itemsMissing(state("air"), state("stone")));
	}

	@Test
	void knowsWhatAnItemCanPlace() {
		assertTrue(Fit.hasItem(state("wall_torch")));
		assertTrue(Fit.hasItem(state("redstone_wire")));
		assertFalse(Fit.hasItem(state("water")));
		assertFalse(Fit.hasItem(state("potted_poppy")));
		assertFalse(Fit.hasItem(state("lily_pad")));
		assertTrue(Fit.isSecondHalf(state("piston_head")));
		assertTrue(Fit.isSecondHalf(state("oak_door[half=upper]")));
		assertTrue(Fit.isSecondHalf(state("red_bed[part=head]")));
		assertFalse(Fit.isSecondHalf(state("oak_stairs[half=top]")));
	}

	@Test
	void supportIsAFullPlainBlock() {
		Setting.Material support = new Config(java.nio.file.Path.of("unused")).support;
		support.set(Blocks.PACKED_ICE);
		assertEquals(Blocks.PACKED_ICE, support.get());
		for (Block bad : new Block[] {Blocks.SAND, Blocks.OAK_SLAB, Blocks.CHEST, Blocks.WATER, Blocks.TORCH, Blocks.OAK_FENCE}) {
			assertFalse(Setting.Material.isValid(bad), bad.toString());
		}
		support.reset();
		assertEquals("None", support.text());
	}
}
