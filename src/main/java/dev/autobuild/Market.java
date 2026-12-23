package dev.autobuild;

import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the lore of auction listings and orders, and decides what to buy. */
final class Market {
	/** One listing: price is for the whole stack. */
	record Offer(int slot, int count, double price) {
		double each() {
			return price / count;
		}
	}

	/** A whole line like "$ 31.2K". Lines like "$ 22 each" say something else. */
	private static final Pattern PRICE = Pattern.compile("(?:price:?\\s*)?\\$\\s*(\\d{1,3}(?:,\\d{3})+|\\d+)(\\.\\d+)?\\s*([KMBT]?)", Pattern.CASE_INSENSITIVE);
	private static final Pattern DELIVERED = Pattern.compile("[\\d,.]*[1-9][\\d,.]*[KMB]?\\s*/\\s*[\\d,.]+[KMB]?\\s+delivered", Pattern.CASE_INSENSITIVE);
	private static final List<String> COLORS = List.of("light_blue_", "light_gray_", "white_", "orange_", "magenta_", "yellow_", "lime_", "pink_",
		"gray_", "cyan_", "purple_", "blue_", "brown_", "green_", "red_", "black_");

	private Market() {
	}

	/** Empty unless exactly one line is a price. */
	static OptionalDouble price(List<String> lore) {
		OptionalDouble price = OptionalDouble.empty();
		for (String line : lore) {
			Matcher matcher = PRICE.matcher(line.strip());
			if (matcher.matches()) {
				if (price.isPresent()) {
					return OptionalDouble.empty();
				}
				double number = Double.parseDouble(matcher.group(1).replace(",", "") + (matcher.group(2) == null ? "" : matcher.group(2)));
				price = OptionalDouble.of(number * switch (matcher.group(3).toUpperCase(Locale.ROOT)) {
					case "K" -> 1e3;
					case "M" -> 1e6;
					case "B" -> 1e9;
					case "T" -> 1e12;
					default -> 1;
				});
			}
		}
		return price;
	}

	/** The biggest listing that is within the buy limit and not much dearer than the cheapest one, or null. The first one of equals. */
	static Offer pick(List<Offer> offers, double buyLimit, double priceLimit) {
		double cheapest = offers.stream().mapToDouble(Offer::each).min().orElse(0);
		return offers.stream().filter(offer -> offer.price <= buyLimit && offer.each() <= cheapest * priceLimit)
			.reduce((best, offer) -> offer.count > best.count ? offer : best).orElse(null);
	}

	/** Enough whole stacks for this many items. */
	static int wholeStacks(int count, int stackSize, int most) {
		return Math.min(Math.ceilDiv(count, stackSize), most) * stackSize;
	}

	/** True for a line like "1/1 Delivered", false for "0/64 Delivered". */
	static boolean hasDelivered(List<String> lore) {
		return lore.stream().anyMatch(line -> DELIVERED.matcher(line.strip()).matches());
	}

	/** What to type after /ah. With stack, the menu lists whole stacks. */
	static String search(String name, boolean stack) {
		return name.toLowerCase(Locale.ROOT) + (stack ? " stack" : "");
	}

	/** "concrete" for gray_concrete, or null for blocks that have no colors. */
	static String family(String id) {
		return COLORS.stream().filter(id::startsWith).findFirst().map(color -> id.substring(color.length())).orElse(null);
	}

	/** Closing one of the pages below "Orders" makes the server open "Orders" again. Closing the collect page does not. */
	static boolean comesBack(String title) {
		return title.startsWith("orders ->") && !title.contains("collect");
	}

	static boolean isMarket(String title) {
		return title.startsWith("orders") || title.startsWith("auction") || title.equals("sell");
	}

	/** The auction house itself, not a page that asks to confirm. */
	static boolean isListing(String title) {
		return title.startsWith("auction (");
	}

	static String show(double price) {
		String[] units = {"", "K", "M", "B", "T"};
		int unit = 0;
		while (price >= 1000 && unit < units.length - 1) {
			price /= 1000;
			unit++;
		}
		return "$" + String.format(Locale.ROOT, price == Math.rint(price) ? "%.0f" : "%.1f", price) + units[unit];
	}
}
