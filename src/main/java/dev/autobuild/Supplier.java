package dev.autobuild;

import dev.autobuild.Config.Supplies;
import dev.autobuild.Market.Offer;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;

/** Gets one missing item at a time: from the player's orders, from the auction house, or with /give. */
final class Supplier {
	private enum Phase {
		IDLE, ORDERS, LIST, EDIT, COLLECT, AUCTION, BUY, GIVE, CLOSE
	}

	private static final int ANSWER_TICKS = 200;
	/** Some servers open an empty menu first and fill it a moment later. */
	private static final int FILL_TICKS = 40;
	private static final int RETRY_TICKS = 600;
	private static final int NO_AUCTION_TICKS = 6000;
	/** A menu that a slow server opens this late is still an answer to our command. */
	private static final int LATE_TICKS = 600;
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
	private Item item;
	private int amount;
	private int before;
	private boolean family;
	private boolean retried;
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
			case ORDERS, LIST, EDIT, COLLECT -> "Looking in your orders for " + name(item);
			case CLOSE -> "Closing menus";
			default -> "Getting " + name(item);
		};
	}

	/** Starts an errand unless this item failed a moment ago. Food always comes from the auction house and has no plan. */
	boolean start(LocalPlayer player, Item wanted, int count, Plan forPlan) {
		if (isBusy() || never.contains(wanted) || now < notBefore.getOrDefault(wanted, 0)) {
			return false;
		}
		item = wanted;
		if (!hasRoom(player)) {
			failWith("Your inventory is full. Make room for missing items");
			return true;
		}
		amount = count;
		plan = forPlan;
		before = Stock.count(player, item);
		family = false;
		retried = false;
		boolean give = plan != null && config.supplies.get() == Supplies.GIVE;
		boolean order = plan != null && config.useOrders.get() && (orders == null || orders.contains(item));
		go(give ? Phase.GIVE : order ? Phase.ORDERS : Phase.AUCTION);
		return true;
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
				plan == null || amount >= item.getDefaultMaxStackSize()));
			case GIVE -> typing.type("give @s " + BuiltInRegistries.ITEM.getKey(item) + " " + Math.min(amount, 5 * item.getDefaultMaxStackSize()));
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
				if (next != Phase.IDLE) {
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
					fail("/give did not work");
				}
			}
			default -> {
			}
		}
		return true;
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
		if (slot >= 0 && got < amount && hasRoom(player) && clicks < size(menu)) {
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
			if (menuTicks > menuWait + FILL_TICKS) {
				fail(unclear ? "the price on /ah is not readable" : "none for sale");
			}
			return;
		}
		offer = Market.pick(offers, config.buyLimit.lo(), config.priceLimit.lo());
		AutoBuild.debug("Offers for {}: {}. Taking {}", item, offers, offer);
		if (offer == null) {
			if (plan != null && config.blockFamily.get() && !family && Market.family(BuiltInRegistries.ITEM.getKey(item).getPath()) != null) {
				family = true;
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
			ItemStack stack = menu.getSlot(slot).getItem();
			if (!stack.isEmpty() && test.test(stack)) {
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

	private static boolean hasRoom(LocalPlayer player) {
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			if (player.getInventory().getItem(slot).isEmpty()) {
				return true;
			}
		}
		return false;
	}
}
