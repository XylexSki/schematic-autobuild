package dev.autobuild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.autobuild.Market.Offer;
import java.util.List;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

class MarketTest {
	@Test
	void readsPricesLikeTheAuctionHouseWritesThem() {
		"""
			$ 31.2K | 31200
			$31.2k | 31200
			$ 950 | 950
			$ 1,250,000 | 1250000
			$ 1.5M | 1500000
			Price: $ 2B | 2000000000
			""".strip().lines().map(line -> line.strip().split(" \\| ")).forEach(row ->
				assertEquals(Double.parseDouble(row[1]), Market.price(List.of("Seller: Steve", row[0], "minecraft:cooked_beef")).orElseThrow(), 0.001, row[0]));
	}

	@Test
	void refusesUnclearPrices() {
		for (String line : List.of("$ 22 each", "31.2K", "$ 31.2X", "$ 1,25", "$", "$ -5", "Was $ 5")) {
			assertEquals(OptionalDouble.empty(), Market.price(List.of(line)), line);
		}
		assertEquals(OptionalDouble.empty(), Market.price(List.of("$ 5", "$ 500K")), "two prices");
		assertEquals(OptionalDouble.empty(), Market.price(List.of()));
	}

	@Test
	void takesTheFirstListingThatIsNotOverpriced() {
		Offer dear = new Offer(0, 64, 500_000);
		Offer fair = new Offer(1, 64, 31_200);
		Offer cheapest = new Offer(2, 64, 20_000);
		assertEquals(fair, Market.pick(List.of(dear, fair, cheapest), 1_000_000, 2));
		assertEquals(dear, Market.pick(List.of(dear), 1_000_000, 2));
		assertNull(Market.pick(List.of(dear), 499_999, 2));
		assertNull(Market.pick(List.of(), 1_000_000, 2));
		// One for 1k allows 128k for a stack of 64, as the option says.
		Offer single = new Offer(5, 1, 1_000);
		assertEquals(0, Market.pick(List.of(new Offer(0, 64, 128_000), single), 1_000_000, 2).slot());
		assertEquals(5, Market.pick(List.of(new Offer(0, 64, 128_001), single), 1_000_000, 2).slot());
	}

	@Test
	void prefersWholeStacks() {
		assertEquals(1, Market.pick(List.of(new Offer(0, 16, 1_000), new Offer(1, 64, 5_000), new Offer(2, 64, 4_000)), 1_000_000, 2).slot());
		assertEquals(64, Market.wholeStacks(1, 64, 5));
		assertEquals(128, Market.wholeStacks(65, 64, 5));
		assertEquals(320, Market.wholeStacks(9999, 64, 5));
		assertEquals(16, Market.wholeStacks(2, 16, 5));
		assertEquals(3, Market.wholeStacks(3, 1, 5));
	}

	@Test
	void readsOrdersAndTitles() {
		assertTrue(Market.hasDelivered(List.of("1 requested", "$ 22 each", "1/1 Delivered", "Order Completed")));
		assertTrue(Market.hasDelivered(List.of("1,280/2,000 Delivered")));
		assertFalse(Market.hasDelivered(List.of("0/64 Delivered")));
		assertFalse(Market.hasDelivered(List.of("64 requested")));
		assertTrue(Market.comesBack("orders -> your orders"));
		assertFalse(Market.comesBack("orders -> collect items"));
		assertFalse(Market.comesBack("orders (page 1)"));
	}

	@Test
	void searchesByName() {
		assertEquals("steak stack", Market.search("Steak", true));
		assertEquals("golden carrot stack", Market.search("Golden Carrot", true));
		assertEquals("oak planks", Market.search("Oak Planks", false));
		assertEquals("concrete", Market.family("gray_concrete"));
		assertEquals("stained_glass", Market.family("light_gray_stained_glass"));
		assertNull(Market.family("stone"));
		assertEquals("$31.2K", Market.show(31_200));
		assertEquals("$950", Market.show(950));
	}

	@Test
	void webhookHidesCoordinatesAndPingsNobody() {
		String body = Webhook.body("Paused: \u00a76Stone at 12, -60, 8 needs \"help\" @everyone");
		assertFalse(body.contains("-60"), body);
		assertTrue(body.contains("Stone needs \\\"help\\\"") && body.contains("\"allowed_mentions\":{\"parse\":[]}"), body);
	}
}
