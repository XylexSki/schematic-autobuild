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
import net.minecraft.world.level.block.Block;

/** Gets one missing item at a time, in whole stacks: from the player's orders, from the auction house, or with /give. Makes room with /sell. */
final class Supplier {
	private enum Phase {
		IDLE, SELL, ORDERS, LIST, EDIT, COLLECT, AUCTION, BUY, GIVE, CLOSE
	}

	private static final int ANSWER_TICKS = 200;
	/** Some servers open an empty menu first and fill it a moment later. */
	private static final int FILL_TICKS = 40;
	private static final int RETRY_TICKS = 600;
	private static final int NO_AUCTION_TICKS = 6000;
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
	private int listingId;
	private int menuTicks;
	private int menuWait;
	private int clicks;
	private Item bought;
	private Offer offer;
	private boolean confirmed;
	private String problem = "";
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

	Supplier(Config config, Random random, Menus menus, Typing typing, BiConsumer<String, Boolean> tell) {
		this.config = config;
		this.random = random;
		this.menus = menus;
		this.typing = typing;
		this.tell = tell;
	}

	/** For a new build. */
	void reset() {
		orders = null;
		retry();
	}

	/** Forgets what went wrong, but not which orders are used up. */
	void retry() {
		notBefore.clear();
		never.clear();
		sellAgain = 0;
		problem = "";
		// The player may have closed one, and the page behind it is about to open.
		lateUntil = now + LATE_TICKS;
	}

	boolean isBusy() {
		return phase != Phase.IDLE;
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

	/** Starts an errand unless this item failed a moment ago. Food is never ordered or replaced by something similar. */
	boolean start(LocalPlayer player, Item wanted, int count, Plan plan, boolean food) {
		if (isBusy() || !mayAsk(wanted)) {
			return false;
		}
		item = wanted;
		amount = count;
		this.plan = plan;
		this.food = food;
		family = false;
		retried = false;
		single = false;
		if (maySell(player)) {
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
		typing.stop();
	}

	private void go(Phase to) {
		phase = to;
		waited = 0;
		clicks = 0;
		confirmed = false;
		String id = BuiltInRegistries.ITEM.getKey(item).getPath();
		switch (to) {
			case ORDERS -> typing.type("order");
			case AUCTION -> typing.type("ah " + Market.search(family ? Market.family(id).replace('_', ' ') : ENGLISH.getOrDefault(item.getDescriptionId(), name(item)),
				!single));
			case GIVE -> typing.type("give @s " + BuiltInRegistries.ITEM.getKey(item) + " " + Market.wholeStacks(amount, item.getDefaultMaxStackSize(), MOST_STACKS));
			case SELL -> typing.type("sell");
			default -> {
			}
		}
	}

	private void closeThen(Phase to) {
		phase = Phase.CLOSE;
		next = to;
		menus.closeAll();
	}

	private void fail(String reason) {
		failWith("Could not get " + name(item) + ": " + reason);
	}

	private void failWith(String text) {
		AutoBuild.debug("No {}: {}", item, text);
		if (!problem.equals(text)) {
			problem = text;
			tell.accept(text, true);
		}
		notBefore.put(item, now + RETRY_TICKS);
		closeThen(Phase.IDLE);
	}

	private void done(String message) {
		problem = "";
		tell.accept(message, false);
		closeThen(Phase.IDLE);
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
		boolean late = waited > config.orderWait.asInt() * 20;
		switch (phase) {
			case SELL -> sell(player);
			case ORDERS -> orders(player, late);
			case LIST -> list(player, late);
			case EDIT -> edit(player, late);
			case COLLECT -> collect(player, late);
			case AUCTION -> auction(player);
			case BUY -> buy(player);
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
	private boolean maySell(LocalPlayer player) {
		int free = freeSlots(player);
		return config.sell.get() && Typing.knows(player, "sell") && now >= sellAgain && (free == 0 || config.smartInventory.get() && free < plan.stacksMissing(wanted -> Stock.count(player, wanted)))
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
				tell.accept("/sell opened no menu", true);
				closeThen(Phase.SELL);
			}
			return;
		}
		int button = find(menu, size(menu), stack -> stack.is(Items.LIME_STAINED_GLASS_PANE) || stack.is(Items.GREEN_STAINED_GLASS_PANE));
		if (button < 0) {
			if (menuTicks > menuWait + FILL_TICKS) {
				tell.accept("The /sell menu has no green glass pane", true);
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
		// The last chest is the button. The first one is the ordered item when somebody orders chests.
		for (int slot = 0; menu != null && slot < size(menu); slot++) {
			chest = menu.getSlot(slot).getItem().is(Items.CHEST) ? slot : chest;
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
		boolean unclear = false;
		for (int slot = 0; slot < page(menu); slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			if (fits(stack)) {
				OptionalDouble price = Market.price(lore(stack));
				unclear |= price.isEmpty();
				if (price.isPresent()) {
					offers.add(new Offer(slot, stack.getCount(), price.getAsDouble()));
				}
			}
		}
		if (offers.isEmpty()) {
			if (menuTicks > menuWait + FILL_TICKS && !food && !family && !single && !unclear) {
				single = true;
				closeThen(Phase.AUCTION);
			} else if (menuTicks > menuWait + FILL_TICKS) {
				fail(unclear ? "the price on /ah is not readable" : "none for sale");
			}
			return;
		}
		offer = Market.pick(offers, config.buyLimit.lo(), config.priceLimit.lo());
		AutoBuild.debug("Offers for {}: {}. Taking {}", item, offers, offer);
		if (offer == null) {
			if (!food && config.blockFamily.get() && !family && Market.family(BuiltInRegistries.ITEM.getKey(item).getPath()) != null) {
				family = true;
				single = false;
				closeThen(Phase.AUCTION);
			} else {
				fail("every listing is above your buy limit");
			}
			return;
		}
		bought = menu.getSlot(offer.slot()).getItem().getItem();
		before = Stock.count(player, bought);
		listingId = menu.containerId;
		click(player, menu, offer.slot(), ClickType.PICKUP);
		go(Phase.BUY);
	}

	private boolean fits(ItemStack stack) {
		return stack.is(item) || family && !stack.isEmpty()
			&& Market.family(BuiltInRegistries.ITEM.getKey(item).getPath()).equals(Market.family(BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath()));
	}

	private void buy(LocalPlayer player) {
		if (Stock.count(player, bought) > before) {
			if (bought != item) {
				plan.swap(item, Block.byItem(bought), offer.count());
			}
			done("Bought " + offer.count() + " " + name(bought) + " for " + Market.show(offer.price()));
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
		for (int slot = 0; slot < size(menu); slot++) {
			ItemStack stack = menu.getSlot(slot).getItem();
			if (stack.is(bought) && Market.price(lore(stack)).orElse(0) > offer.price()) {
				fail("the price went up");
				return;
			}
		}
		int button = find(menu, size(menu), stack -> CONFIRM.matcher(plain(stack.getHoverName().getString())).find());
		if (button < 0) {
			button = find(menu, size(menu), stack -> stack.is(Items.LIME_STAINED_GLASS_PANE));
		}
		if (button >= 0) {
			click(player, menu, button, ClickType.PICKUP);
			confirmed = true;
		}
	}

	// ---- menus ----

	/** The open server menu when its title fits and it had time to load, else null. */
	private ChestMenu open(Predicate<String> title) {
		if (!(mc.screen instanceof ContainerScreen screen) || !title.test(Menus.title(screen))) {
			return null;
		}
		if (menuId != screen.getMenu().containerId) {
			menuId = screen.getMenu().containerId;
			menuTicks = 0;
			menuWait = Math.max(2, Builder.ticks(config.openWait.sample(random)));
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
