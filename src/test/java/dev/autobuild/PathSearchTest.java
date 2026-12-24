package dev.autobuild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.autobuild.PathSearch.Move;
import dev.autobuild.PathSearch.Spot;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class PathSearchTest {
	/** Columns of a height map, 0 to 9 high. A space is a bottomless hole, w is water with its surface in the block below height 1. */
	private static PathSearch open(boolean jump, boolean sprint, double drop, String... rows) {
		PathSearch.Ground ground = new PathSearch.Ground() {
			private char at(int x, int z) {
				return z < 0 || z >= rows.length || x < 0 || x >= rows[z].length() ? ' ' : rows[z].charAt(x);
			}

			private double top(int x, int z) {
				return at(x, z) == ' ' ? -100 : at(x, z) == 'w' ? 0.5 : at(x, z) - '0';
			}

			@Override
			public double floor(int x, int y, int z) {
				return Math.floor(top(x, z)) == y ? top(x, z) : Double.NaN;
			}

			@Override
			public boolean fits(int x, double feet, int z) {
				return feet >= top(x, z);
			}

			@Override
			public boolean isWater(int x, int y, int z) {
				return at(x, z) == 'w' && y <= 0;
			}

			@Override
			public boolean isSafeToFall(int x, int y, int z) {
				return at(x, z) != ' ';
			}
		};
		return new PathSearch(ground, new BlockPos(0, rows[0].charAt(0) - '0', 0), rows[0].charAt(0) - '0', jump, sprint, drop);
	}

	private static PathSearch search(boolean jump, boolean sprint, String... rows) {
		PathSearch search = open(jump, sprint, 3, rows);
		while (!search.work(System.nanoTime() + 1000, Double.MAX_VALUE)) {
			// Small deadlines on purpose: the search must go on where it stopped.
		}
		return search;
	}

	private static Spot find(boolean jump, boolean sprint, String row, int x, int y) {
		return search(jump, sprint, row).at(new BlockPos(x, y, 0));
	}

	@Test
	void climbsStairsButNotWalls() {
		assertNotNull(find(true, true, "0123", 3, 3));
		assertNull(find(true, true, "0023", 2, 2));
		assertNull(find(false, true, "01", 1, 1));
	}

	@Test
	void dropsThreeButNotFour() {
		assertNotNull(find(true, true, "30", 1, 0));
		assertNull(find(true, true, "40", 1, 0));
	}

	@Test
	void doesNotCutCornersOrCrossDeadlyHoles() {
		assertNull(search(true, true, "05", "50").at(new BlockPos(1, 0, 1)));
		assertNull(search(true, true, "0 ", " 0").at(new BlockPos(1, 0, 1)));
		assertNull(find(true, true, "0 0", 2, 0));
	}

	@Test
	void takesTheShortWay() {
		PathSearch search = search(true, true, "0000", "0550", "0000");
		Spot goal = search.at(new BlockPos(3, 0, 0));
		assertEquals(3, goal.cost());
		assertEquals(List.of(0, 3), search.path(goal).stream().map(spot -> spot.pos().getX()).toList());
		// Around a corner it needs a spot in between, because the body is wide.
		assertEquals(3, search(true, true, "05", "00").path(search(true, true, "05", "00").at(new BlockPos(1, 0, 1))).size());
	}

	@Test
	void jumpsOverGaps() {
		assertEquals(Move.LEAP, find(true, false, "505", 2, 5).move());
		assertEquals(Move.LEAP, find(true, true, "5005", 3, 5).move());
		assertEquals(Move.LEAP, find(true, true, "50005", 4, 5).move());
		assertEquals(Move.LEAP, find(true, true, "5006", 3, 6).move());
		assertEquals(Move.LEAP, find(true, true, "50003", 4, 3).move());
		assertNull(find(true, true, "500005", 5, 5));
		assertNull(find(true, true, "50006", 4, 6));
		assertNull(find(true, false, "5005", 3, 5));
		assertNull(find(false, true, "505", 2, 5));
		// Something in the way of the head.
		assertNull(find(true, true, "575", 2, 5));
	}

	@Test
	void findsDistantSpotsWhenItGoesTowardsThem() {
		// Two floors with a wall in between, and a hole in the wall far to the side.
		String[] rows = new String[120];
		Arrays.fill(rows, "0".repeat(60) + "9" + "0".repeat(99));
		rows[70] = "0".repeat(160);
		BlockPos goal = new BlockPos(150, 0, 60);
		PathSearch around = search(true, true, rows);
		assertNull(around.at(goal));
		assertTrue(around.reached() < Math.sqrt(goal.distSqr(BlockPos.ZERO)));
		PathSearch search = open(true, true, 3, rows).towards(goal, null);
		while (!search.isDone()) {
			search.next();
		}
		assertNotNull(search.at(goal));
		assertNotNull(search.at(goal.offset(4, 0, 4)));
		assertEquals(List.of(), PathSearch.placed(search.at(goal)));
	}

	@Test
	void swimsWithoutJumping() {
		Spot goal = find(false, true, "1ww1", 3, 1);
		assertNotNull(goal);
		assertEquals(Move.SWIM, goal.from().move());
	}

	@Test
	void placesAsFewBlocksAsPossible() {
		assertEquals(3, placed(true, "00000", new BlockPos(2, 3, 0)).size());
		assertEquals(List.of(new BlockPos(3, 2, 0), new BlockPos(2, 2, 0), new BlockPos(1, 2, 0)), placed(false, "3   3", new BlockPos(4, 3, 0)));
		// From the block that is there already.
		assertEquals(1, placed(true, "0010000", new BlockPos(2, 2, 0)).size());
	}

	@Test
	void getsHurtOnlyToSaveBlocks() {
		assertEquals(List.of(), placed(true, "50", new BlockPos(1, 0, 0)));
		assertNull(find(true, true, "50", 1, 0));
	}

	private static List<BlockPos> placed(boolean jump, String row, BlockPos goal) {
		PathSearch search = open(jump, true, 6, row).towards(goal, pos -> true);
		while (!search.isDone()) {
			Spot spot = search.next();
			if (spot != null && spot.pos().equals(goal)) {
				return PathSearch.placed(spot);
			}
		}
		throw new AssertionError("no way to " + goal);
	}
}
