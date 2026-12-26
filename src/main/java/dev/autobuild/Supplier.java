package dev.autobuild;

import dev.autobuild.Config.Supplies;
import dev.autobuild.Market.Offer;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/**
 * Gets one missing item at a time, in whole stacks: from the player's orders, from the auction house, or with /give. Makes room with /sell.
 * After each errand it is done and waits for the builder, which starts the next one or closes it. The auction house stays open until then.
 */
final class Supplier {
	private enum Phase {
		IDLE, SELL, ORDERS, LIST, EDIT, COLLECT, AUCTION, PAGE, BUY, BACK, GIVE, CLOSE, DONE
	}

	interface Swap {
		void swap(Item from, Item to, int count);
	}

	private static final int ANSWER_TICKS = 200;
	/** Some servers open an empty menu first and fill it a moment later. */
	private static final int FILL_TICKS = 40;
	private static final int RETRY_TICKS = 600;
	private static final int NO_AUCTION_TICKS = 6000;
	/** The server shows the list again this long after a purchase, or not at all. */
	private static final int BACK_TICKS = 30;
	/** No confirm page after this long: somebody else was faster. No other page of the list: this was the last one. */
	private static final int LOST_TICKS = 60;
	/** shortcut: looks at 450 listings at most, make it an option when that is not enough. */
	private static final int MOST_PAGES = 10;
	private static final int MOST_LOST = 3;
	/** A menu that a slow server opens this late is still an answer to our command. */
	private static final int LATE_TICKS = 600;
	/** The most stacks of one item to fetch at once, so there is room for others. */
	private static final int MOST_STACKS = 5;
	/** The game's own English names. Resource packs and other languages change what the player sees, and /ah would not find that. */
	private static final Map<String, String> ENGLISH = new HashMap<>();
	private static final Pattern CONFIRM = Pattern.compile("\\b(confirm|accept)\\b", Pattern.CASE_INSENSITIVE);

	static {
		try (InputStream names = Language.class.getResourceAsStream("/assets/minecraft/lang/en_us.json")) {
			Language.loadFromJson(names, ENGLISH::put);
		} catch (IOException | RuntimeException e) {
			AutoBuild.LOG.error("Cannot read the English item names. /ah gets the shown names instead", e);
		}
	}

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Random random;
	private final Menus menus;
	private final Typing typing;
	private final BiConsumer<String, Boolean> tell;
	private final Swap swap;

	private Phase phase = Phase.IDLE;
	private Phase next;
	private Plan plan;
	private boolean food;
	private Item item;
	private int amount;
	private int before;
	private boolean family;
	private boolean retried;
	/** Nobody sells whole stacks of it. */
	private boolean single;
	private int waited;
	private int menuId;
	/** The menu that was already open when the command was sent, or -1. It is not the answer. */
	private int stale = -1;
	private int listingId;
	private int menuTicks;
	private int menuWait;
	private int clicks;
	private Item bought;
	private Offer offer;
	/** The listing as it looked before the purchase. */
	private ItemStack sold = ItemStack.EMPTY;
	/** What the cheapest listing since the last search costs each, or infinite right after a search. */
	private double cheapest;
	/** How many pages it looked at since the last search, and what was on the last one. */
	private int pages;
	private List<ItemStack> seen = List.of();
	/** Since the last search: it bought something, saw listings that cost too much, or saw some without a clear price. */
	private boolean shopped;
	private boolean dear;
	private boolean unclear;
	/** The list is open again after a purchase, so there may be more to buy without a new search. */
	private boolean again;
	private int lost;
	private boolean confirmed;
	/** This server asks to confirm every purchase. */
	private boolean asks;
	private String problem = "";
	/** What went wrong and was said already, with the item it was last about. */
	private final Map<String, Item> told = new HashMap<>();
	private int now;
	private int lateUntil;
	/** Items with something to collect. Null until the list was read once. */
	private Set<Item> orders;
	private final Map<Item, Integer> notBefore = new HashMap<>();
	private final Set<Item> never = new HashSet<>();
	/** What /sell got, and how many of each there were before. */
	private final Map<Item, Integer> selling = new LinkedHashMap<>();
	private final Set<Integer> offered = new HashSet<>();
	private int sellAgain;

	Supplier(Config config, Random random, Menus menus, Typing typing, BiConsumer<String, Boolean> tell, Swap swap) {
		this.config = config;
		this.random = random;
		this.menus = menus;
		this.typing = typing;
		this.tell = tell;
		this.swap = swap;
	}

	/** For a new build. */
	void reset() {
		orders = null;
		asks = false;
		retry();
	}

	/** Forgets what went wrong, but not which orders are used up. */
	void retry() {
		notBefore.clear();
		never.clear();
		sellAgain = 0;
		problem = "";
		told.clear();
		// The player may have closed one, and the page behind it is about to open.
		lateUntil = now + LATE_TICKS;
	}

	boolean isBusy() {
		return phase != Phase.IDLE;
	}

	/** An errand is over, and the builder has to start the next one or close it. */
	boolean isDone() {
		return phase == Phase.DONE;
	}

	void close() {
		again = false;
		closeThen(Phase.IDLE);
	}

	boolean ownsScreen() {
		return isBusy() && mc.screen instanceof ContainerScreen;
	}

	/** An auction or order menu that opened after the errand was already given up. */
	boolean isLate() {
		return !isBusy() && now < lateUntil && mc.screen instanceof ContainerScreen && Market.isMarket(Menus.title(mc.screen));
	}

	/** Why the last errand failed, or nothing. */
	String problem() {
		return problem;
	}

	String status() {
		return switch (phase) {
			case SELL -> "Selling what the build does not need";
			case ORDERS, LIST, EDIT, COLLECT -> "Looking in your orders for " + name(item);
			case CLOSE -> "Closing menus";
			default -> "Getting " + name(item);
		};
	}

	/** False when this item failed a moment ago. */
	boolean mayAsk(Item wanted) {
		return !never.contains(wanted) && now >= notBefore.getOrDefault(wanted, 0);
	}

	/**
	 * Starts an errand unless this item failed a moment ago. Slots is the room for everything that is missing now.
	 * Food is never ordered or replaced by something similar.
	 */
	boolean start(LocalPlayer player, Item wanted, int count, int slots, Plan plan, boolean food) {
		if (isBusy() && !isDone() || !mayAsk(wanted)) {
			return false;
		}
		boolean goOn = again && wanted == item && isListOpen();
		again = false;
		lost = 0;
		amount = count;
		this.plan = plan;
		if (goOn) {
			look();
			return true;
		}
		item = wanted;
		this.food = food;
		family = false;
		retried = false;
		single = false;
		if (maySell(player, slots)) {
			offered.clear();
			selling.clear();
			go(Phase.SELL);
		} else {
			fetch(player);
		}
		return true;
	}

	private void fetch(LocalPlayer player) {
		if (freeSlots(player) == 0) {
			failWith("Your inventory is full. Make room for missing items");
			return;
		}
		before = Stock.count(player, item);
		boolean give = config.supplies.get() == Supplies.GIVE || !Typing.knows(player, "ah");
		boolean order = !food && config.useOrders.get() && Typing.knows(player, "order") && (orders == null || orders.contains(item));
		go(give ? Phase.GIVE : order ? Phase.ORDERS : Phase.AUCTION);
	}

	void stop() {
		if (ownsScreen() && mc.player != null) {
			mc.screen.onClose();
		}
		phase = Phase.IDLE;
		again = false;
		typing.stop();
	}

	private void go(Phase to) {
		phase = to;
		waited = 0;
		clicks = 0;
		confirmed = false;
		String id = BuiltInRegistries.ITEM.getKey(item).getPath();
		String command = switch (to) {
			case ORDERS -> "order";
			case AUCTION -> "ah " + Market.search(family ? Market.family(id).replace('_', ' ') : ENGLISH.getOrDefault(item.getDescriptionId(), name(item)), !single);
			case GIVE -> "give @s " + BuiltInRegistries.ITEM.getKey(item) + " " + Market.wholeStacks(amount, item.getDefaultMaxStackSize(), MOST_STACKS);
			case SELL -> "sell";
			default -> null;
		};
		stale = command != null && mc.screen instanceof ContainerScreen screen ? screen.getMenu().containerId : -1;
		if (command != null) {
			cheapest = Double.POSITIVE_INFINITY;
			pages = 1;
			shopped = false;
			dear = false;
			unclear = false;
			typing.type(command);
		}
	}

	/** Looks at the open list for a moment, as at a new one. */
	private void look() {
		phase = Phase.AUCTION;
		waited = 0;
		menuId = -1;
	}

	private void closeThen(Phase to) {
		phase = Phase.CLOSE;
		next = to;
		menus.closeAll();
	}

	private void finish() {
		if (isListOpen()) {
			phase = Phase.DONE;
		} else {
			closeThen(Phase.DONE);
		}
	}

	private boolean isListOpen() {
		return mc.screen instanceof ContainerScreen && Market.isListing(Menus.title(mc.screen));
	}

	private void fail(String reason) {
		failWith("Could not get " + name(item) + ": " + reason);
	}

	private void failWith(String text) {
		AutoBuild.debug("No {}: {}", item, text);
		problem = text;
		complain(text);
		notBefore.put(item, now + RETRY_TICKS);
		finish();
	}

	/** Says it once until it gets this item. Two missing items would take turns with their messages all night. */
	private void complain(String text) {
		if (told.put(text, item) == null) {
			tell.accept(text, true);
		}
	}

	private void got(String message) {
		problem = "";
		told.values().removeIf(item::equals);
		tell.accept(message, false);
	}

	private void done(String message) {
		got(message);
		finish();
	}

	/** Returns true while there is something to do. */
	boolean tick(LocalPlayer player) {
		now++;
		if (!isBusy()) {
			return false;
		}
		if (phase == Phase.CLOSE) {
			if (!menus.tick()) {
				phase = Phase.IDLE;
				if (next == Phase.SELL) {
					sold(player);
					fetch(player);
				} else if (next != Phase.IDLE) {
					go(next);
				}
			}
			return isBusy();
		}
		if (typing.tick(player)) {
			return true;
		}
		if (waited++ == 0) {
			lateUntil = now + LATE_TICKS;
		}
		// A page that opened in time still gets its own wait.
		boolean late = waited > config.orderWait.asInt() * 20 + menuWait;
		switch (phase) {
			case SELL -> sell(player);
			case ORDERS -> orders(player, late);
			case LIST -> list(player, late);
			case EDIT -> edit(player, late);
			case COLLECT -> collect(player, late);
			case AUCTION -> auction(player);
			case PAGE -> page();
			case BUY -> buy(player);
			case BACK -> back();
			case GIVE -> {
				if (Stock.count(player, item) > before) {
					done("Got " + name(item) + " with /give");
				} else if (waited > ANSWER_TICKS) {
					fail("/give did not work. It needs cheats or operator rights");
				}
			}
			default -> {
			}
		}
		return true;
	}

	// ---- /sell ----

	/** When there is no room, or with Smart inventory not enough room for everything that is missing. */
	private boolean maySell(LocalPlayer player, int slots) {
		int free = freeSlots(player);
		return config.sell.get() && Typing.knows(player, "sell") && now >= sellAgain && (free == 0 || config.smartInventory.get() && free < slots)
			&& player.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> isJunk(player, stack));
	}

	private boolean isJunk(LocalPlayer player, ItemStack stack) {
		return Junk.isJunk(stack, Stock.count(player, stack.getItem()), plan, config.support.get().asItem());
	}

	/** Puts everything the build does not need into the menu, then presses the green glass pane. */
	private void sell(LocalPlayer player) {
		if (confirmed) {
			// Closing the menu too early could give the items back.
			if (!(mc.screen instanceof ContainerScreen) || ++clicks > FILL_TICKS) {
				closeThen(Phase.SELL);
			}
			return;
		}
		ChestMenu menu = open(title -> title.contains("sell"));
		if (menu == null) {
			if (waited > ANSWER_TICKS) {
				complain("/sell opened no menu");
				closeThen(Phase.SELL);
			}
			return;
		}
		int button = find(menu, size(menu), stack -> stack.is(Items.LIME_STAINED_GLASS_PANE) || stack.is(Items.GREEN_STAINED_GLASS_PANE));
		if (button < 0) {
			if (menuTicks > menuWait + FILL_TICKS) {
				complain("The /sell menu has no green glass pane");
				closeThen(Phase.SELL);
			}
			return;
		}
		menuTicks = 0;
		menuWait = Builder.ticks(config.inventorySpeed.sample(random));
		boolean room = find(menu, size(menu), ItemStack::isEmpty) >= 0;
		for (int slot = size(menu); room && slot < menu.slots.size(); slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			if (!offered.contains(slot) && isJunk(player, stack)) {
				offered.add(slot);
				selling.computeIfAbsent(stack.getItem(), sold -> Stock.count(player, sold));
				click(player, menu, slot, ClickType.QUICK_MOVE);
				return;
			}
		}
		click(player, menu, button, ClickType.PICKUP);
		confirmed = true;
		clicks = 0;
	}

	/** Says what is really gone. */
	private void sold(LocalPlayer player) {
		String gone = selling.entrySet().stream().filter(entry -> entry.getValue() > Stock.count(player, entry.getKey()))
			.map(entry -> entry.getValue() - Stock.count(player, entry.getKey()) + " " + name(entry.getKey())).collect(Collectors.joining(", "));
		if (gone.isEmpty()) {
			sellAgain = now + RETRY_TICKS;
		} else {
			tell.accept("Sold with /sell: " + gone, false);
		}
	}

	// ---- orders ----

	private void orders(LocalPlayer player, boolean late) {
		ChestMenu menu = open(title -> title.startsWith("orders") && !title.contains("->"));
		int button = menu == null ? -1 : find(menu, size(menu), stack -> plain(stack.getHoverName().getString()).equalsIgnoreCase("Your Orders"));
		if (button >= 0) {
			click(player, menu, button, ClickType.PICKUP);
			go(Phase.LIST);
		} else if (late && !retried) {
			retried = true;
			closeThen(Phase.ORDERS);
		} else if (late) {
			orders = new HashSet<>();
			closeThen(Phase.AUCTION);
		}
	}

	private void list(LocalPlayer player, boolean late) {
		ChestMenu menu = open(title -> title.contains("your orders"));
		if (menu == null) {
			if (late) {
				closeThen(Phase.AUCTION);
			}
			return;
		}
		orders = new HashSet<>();
		for (int slot = 0; slot < page(menu); slot++) {
			if (Market.hasDelivered(lore(menu.getSlot(slot).getItem()))) {
				orders.add(menu.getSlot(slot).getItem().getItem());
			}
		}
		int slot = find(menu, page(menu), stack -> stack.is(item) && Market.hasDelivered(lore(stack)));
		if (slot >= 0) {
			click(player, menu, slot, ClickType.PICKUP);
			go(Phase.EDIT);
		} else if (menuTicks > menuWait + FILL_TICKS) {
			AutoBuild.debug("Nothing to collect for {}, only {}", item, orders);
			closeThen(Phase.AUCTION);
		}
	}

	private void edit(LocalPlayer player, boolean late) {
		ChestMenu menu = open(title -> title.contains("edit order"));
		int chest = -1;
		// The button is a chest, in whatever slot. When somebody orders chests there are two, and the ordered one comes first or says how many were delivered.
		for (int slot = 0; menu != null && slot < size(menu); slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			if (stack.is(Items.CHEST) && (chest < 0 || !Market.hasDelivered(lore(stack)))) {
				chest = slot;
			}
		}
		if (chest >= 0) {
			click(player, menu, chest, ClickType.PICKUP);
			go(Phase.COLLECT);
		} else if (late) {
			orders.remove(item);
			closeThen(Phase.AUCTION);
		}
	}

	private void collect(LocalPlayer player, boolean late) {
		ChestMenu menu = open(title -> title.contains("collect"));
		if (menu == null) {
			if (late) {
				orders.remove(item);
				closeThen(Phase.AUCTION);
			}
			return;
		}
		int got = Stock.count(player, item) - before;
		int slot = find(menu, page(menu), stack -> stack.is(item));
		if (slot >= 0 && got < Market.wholeStacks(amount, item.getDefaultMaxStackSize(), MOST_STACKS) && freeSlots(player) > 0 && clicks < size(menu)) {
			clicks++;
			click(player, menu, slot, ClickType.QUICK_MOVE);
			menuTicks = 0;
			menuWait = Builder.ticks(config.inventorySpeed.sample(random));
		} else if (got > 0 || menuTicks > menuWait + FILL_TICKS) {
			if (slot < 0 || got == 0) {
				orders.remove(item);
			}
			if (got > 0) {
				done("Collected " + got + " " + name(item) + " from your orders");
			} else {
				closeThen(Phase.AUCTION);
			}
		}
	}

	// ---- auction house ----

	private void auction(LocalPlayer player) {
		if (mc.screen instanceof ContainerScreen && Menus.title(mc.screen).startsWith("orders")) {
			// It came back later than expected.
			closeThen(Phase.AUCTION);
			return;
		}
		ChestMenu menu = open(title -> title.startsWith("auction"));
		if (menu == null) {
			if (waited > ANSWER_TICKS) {
				fail("/ah opened no auction house");
				// This server probably has none, so do not ask all the time.
				notBefore.put(item, now + NO_AUCTION_TICKS);
			}
			return;
		}
		List<Offer> offers = new ArrayList<>();
		boolean hidden = false;
		for (int slot = 0; slot < page(menu); slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			if (fits(stack)) {
				OptionalDouble price = Market.price(lore(stack));
				hidden |= price.isEmpty();
				if (price.isPresent()) {
					offers.add(new Offer(slot, stack.getCount(), price.getAsDouble()));
				}
			}
		}
		boolean any = !offers.isEmpty();
		double lowest = offers.stream().mapToDouble(Offer::each).reduce(cheapest, Math::min);
		// What is left on the list, or on the next page, must not cost much more than what it started with.
		offers.removeIf(left -> left.each() > cheapest * config.priceLimit.lo());
		offer = Market.pick(offers, config.buyLimit.lo(), config.priceLimit.lo());
		if (offer == null) {
			if (menuTicks > menuWait + FILL_TICKS) {
				AutoBuild.debug("Nothing to buy for {} on page {}: {}", item, pages, offers);
				cheapest = lowest;
				dear |= any;
				unclear |= hidden;
				turnPage(player, menu);
			}
			return;
		}
		AutoBuild.debug("Offers for {}: {}. Taking {}", item, offers, offer);
		cheapest = lowest;
		sold = menu.getSlot(offer.slot()).getItem().copy();
		bought = sold.getItem();
		before = Stock.count(player, bought);
		listingId = menu.containerId;
		click(player, menu, offer.slot(), ClickType.PICKUP);
		go(Phase.BUY);
	}

	private void turnPage(LocalPlayer player, ChestMenu menu) {
		int arrow = -1;
		// The one on the left goes back.
		for (int slot = size(menu) - 4; slot < size(menu); slot++) {
			if (menu.getSlot(slot).getItem().is(Items.ARROW)) {
				arrow = slot;
			}
		}
		boolean empty = find(menu, page(menu), stack -> !stack.isEmpty()) < 0;
		if (arrow < 0 || empty || pages >= MOST_PAGES || !config.nextPage.get()) {
			searchElse();
			return;
		}
		pages++;
		listingId = menu.containerId;
		seen = menu.getItems().subList(0, page(menu));
		click(player, menu, arrow, ClickType.PICKUP);
		go(Phase.PAGE);
	}

	/** The next page is a new menu, or the same one with other items. */
	private void page() {
		if (isListOpen()) {
			ChestMenu menu = ((ContainerScreen) mc.screen).getMenu();
			if (menu.containerId != listingId || !ItemStack.listMatches(seen, menu.getItems().subList(0, page(menu)))) {
				look();
				return;
			}
		}
		if (waited > LOST_TICKS) {
			searchElse();
		}
	}

	/** There was nothing to buy on any page. */
	private void searchElse() {
		if (shopped) {
			go(Phase.AUCTION);
		} else if (dear) {
			if (!food && config.blockFamily.get() && !family && Market.family(BuiltInRegistries.ITEM.getKey(item).getPath()) != null) {
				family = true;
				single = false;
				go(Phase.AUCTION);
			} else {
				fail("every listing is above your buy limit");
			}
		} else if (!food && !family && !single && !unclear) {
			single = true;
			go(Phase.AUCTION);
		} else {
			fail(unclear ? "the price on /ah is not readable" : "none for sale");
		}
	}

	private boolean fits(ItemStack stack) {
		return stack.is(item) || family && !stack.isEmpty()
			&& Market.family(BuiltInRegistries.ITEM.getKey(item).getPath()).equals(Market.family(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath()));
	}

	private void buy(LocalPlayer player) {
		if (Stock.count(player, bought) > before) {
			if (bought != item) {
				swap.swap(item, bought, offer.count());
			}
			shopped = true;
			got("Bought " + offer.count() + " " + name(bought) + " for " + Market.show(offer.price()));
			go(Phase.BACK);
			return;
		}
		if (asks && !confirmed && waited > LOST_TICKS) {
			// Nothing was paid without a confirm page.
			if (++lost >= MOST_LOST) {
				fail("other players were faster");
			} else {
				go(Phase.AUCTION);
			}
			return;
		}
		if (waited > ANSWER_TICKS) {
			// Buying again without knowing what happened could waste money.
			never.add(item);
			fail("the item did not arrive. It will not try again until you pause and resume");
			return;
		}
		ChestMenu menu = confirmed ? null : open(title -> !Market.isListing(title));
		if (menu == null || menu.containerId == listingId) {
			return;
		}
		int button = find(menu, size(menu), stack -> CONFIRM.matcher(plain(stack.getHoverName().getString())).find());
		if (button < 0) {
			button = find(menu, size(menu), stack -> stack.is(Items.LIME_STAINED_GLASS_PANE));
		}
		for (int slot = 0; slot < size(menu); slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			OptionalDouble price = Market.price(lore(stack));
			// The list can change just before the click, and then something else is for sale here.
			boolean other = !stack.is(bought) && slot != button;
			if (price.isPresent() && (other || price.getAsDouble() > offer.price())) {
				fail(other ? "the confirm page shows another item" : "the price went up");
				return;
			}
		}
		if (button >= 0) {
			click(player, menu, button, ClickType.PICKUP);
			confirmed = true;
			asks = true;
		}
	}

	/** After a purchase, the list comes back as a new menu, or it never closed and the listing is gone from it. */
	private void back() {
		if (isListOpen()) {
			ChestMenu menu = ((ContainerScreen) mc.screen).getMenu();
			again = menu.containerId != listingId || !ItemStack.matches(menu.getSlot(offer.slot()).getItem(), sold);
		}
		if (again || waited > BACK_TICKS) {
			finish();
		}
	}

	// ---- menus ----

	/** The open server menu when its title fits and it had time to load, else null. */
	private ChestMenu open(Predicate<String> title) {
		if (!(mc.screen instanceof ContainerScreen screen) || screen.getMenu().containerId == stale || !title.test(Menus.title(screen))) {
			return null;
		}
		if (menuId != screen.getMenu().containerId) {
			menuId = screen.getMenu().containerId;
			menuTicks = 0;
			boolean slow = config.orderDelay.get() && Menus.title(screen).startsWith("orders");
			menuWait = Math.max(2, Builder.ticks((slow ? config.orderDelayTime : config.openWait).sample(random)));
			AutoBuild.debug("Menu \"{}\"", Menus.title(screen));
		}
		return ++menuTicks > menuWait ? screen.getMenu() : null;
	}

	private static int size(ChestMenu menu) {
		return menu.getRowCount() * 9;
	}

	/** Everything but the buttons in the last row. */
	private static int page(ChestMenu menu) {
		return size(menu) - 9;
	}

	private static int find(ChestMenu menu, int end, Predicate<ItemStack> test) {
		for (int slot = 0; slot < end; slot++) {
			if (test.test(menu.getSlot(slot).getItem())) {
				return slot;
			}
		}
		return -1;
	}

	private void click(LocalPlayer player, ChestMenu menu, int slot, ClickType type) {
		AutoBuild.debug("Clicking slot {}: {}", slot, menu.getSlot(slot).getItem());
		// The server has as long to answer this click as it had for the last one.
		waited = 0;
		mc.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, type, player);
	}

	private static List<String> lore(ItemStack stack) {
		return stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines().stream().map(line -> plain(line.getString())).toList();
	}

	private static String plain(String text) {
		return ChatFormatting.stripFormatting(text).strip();
	}

	private static String name(Item item) {
		return new ItemStack(item).getItemName().getString();
	}

	static int freeSlots(LocalPlayer player) {
		return (int) player.getInventory().getNonEquipmentItems().stream().filter(ItemStack::isEmpty).count();
	}
}
