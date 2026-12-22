package dev.autobuild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

class PathSearchTest {
	/** Columns of a height map, 0 to 9 high. A space is a bottomless hole. */
	private static PathSearch search(String... rows) {
		PathSearch.Ground ground = new PathSearch.Ground() {
			private double top(int x, int z) {
				return z < 0 || z >= rows.length || x < 0 || x >= rows[z].length() || rows[z].charAt(x) == ' ' ? -100 : rows[z].charAt(x) - '0';
			}

			@Override
			public double floor(int x, int y, int z) {
				return top(x, z) == y ? y : Double.NaN;
			}

			@Override
			public boolean fits(int x, double feet, int z) {
				return feet >= top(x, z);
			}
		};
		PathSearch search = new PathSearch(ground, new BlockPos(0, (int) (rows[0].charAt(0) - '0'), 0), rows[0].charAt(0) - '0');
		while (!search.work(System.nanoTime() + 1000, Double.MAX_VALUE)) {
			// Small deadlines on purpose: the search must go on where it stopped.
		}
		return search;
	}

	@Test
	void climbsStairsButNotWalls() {
		assertNotNull(search("0123").at(new BlockPos(3, 3, 0)));
		assertNull(search("0023").at(new BlockPos(2, 2, 0)));
	}

	@Test
	void dropsThreeButNotFour() {
		assertNotNull(search("30").at(new BlockPos(1, 0, 0)));
		assertNull(search("40").at(new BlockPos(1, 0, 0)));
	}

	@Test
	void doesNotCutCornersOrCrossHoles() {
		assertNull(search("05", "50").at(new BlockPos(1, 0, 1)));
		assertNull(search("0 ", " 0").at(new BlockPos(1, 0, 1)));
		assertNull(search("0 0").at(new BlockPos(2, 0, 0)));
	}

	@Test
	void takesTheShortWay() {
		PathSearch search = search("0000", "0550", "0000");
		assertEquals(3, search.at(new BlockPos(3, 0, 0)).cost());
		assertEquals(4, PathSearch.path(search.at(new BlockPos(3, 0, 0))).size());
	}
}
