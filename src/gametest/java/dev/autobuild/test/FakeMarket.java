package dev.autobuild.test;

import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.phys.Vec3;

/** The /ah, /order, /sell and home commands of a DonutSMP-like server, with the menus from the screenshots. */
final class FakeMarket {
	/** What the server shows after a purchase: the first page as a new menu, nothing, or no confirm page and the same menu all the time, also for other pages. */
	enum After {
		LIST, CLOSED, SAME
	}

	interface OnClick {
		void click(ServerPlayer player, int slot, ClickType type);
	}

	/** Everything the mod did, in order. */
	static final List<String> LOG = new CopyOnWriteArrayList<>();
	/** What /ah lists for a search. */
	static final Map<String, List<ItemStack>> LISTINGS = new HashMap<>();
	static final List<ItemStack> ORDERED = new ArrayList<>();
	static final Map<String, Vec3> HOMES = new HashMap<>();
	static volatile boolean mainHomeWorks = true;
	/** Shown on the confirm page instead of the listed item. */
	static volatile ItemStack confirmShows;
	static volatile boolean delivers = true;
	static volatile After after = After.LIST;
	/** After the first purchase, this many clicks on a listing do nothing, because somebody else was faster. */
	static volatile int taken;
	/** The last page has an arrow to the next one, too, but it does nothing. */
	static volatile boolean arrowStays;
	/** The slot of the chest on the Edit Order page. */
	static volatile int chest = 13;
	/** False for a world without the commands of a server. */
	static volatile boolean open = true;
	/** The page behind the closed one opens this many ticks later. */
	private static final int LAG = 6;
	private static final List<Runnable> LATER = new ArrayList<>();
	/** The server closes a menu itself when it opens the next one. */
	private static boolean replacing;
	private static int due;

	private FakeMarket() {
	}

	static void reset() {
		LOG.clear();
		LISTINGS.clear();
		ORDERED.clear();
		HOMES.clear();
		mainHomeWorks = true;
		confirmShows = null;
		delivers = true;
		after = After.LIST;
		taken = 0;
		arrowStays = false;
		chest = 13;
		open = true;
	}

	static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> {
			dispatcher.register(Commands.literal("ah").requires(source -> open).then(Commands.argument("search", StringArgumentType.greedyString()).executes(c -> {
				String search = StringArgumentType.getString(c, "search");
				LOG.add("/ah " + search);
				auction(c.getSource().getPlayerOrException(), LISTINGS.getOrDefault(search, List.of()), 0);
				return 1;
			})));
			dispatcher.register(Commands.literal("order").requires(source -> open).executes(c -> {
				LOG.add("/order");
				orders(c.getSource().getPlayerOrException());
				return 1;
			}));
			dispatcher.register(Commands.literal("sell").requires(source -> open).executes(c -> {
				LOG.add("/sell");
				SimpleContainer container = new SimpleContainer(54);
				container.setItem(53, named(Items.LIME_STAINED_GLASS_PANE, " "));
				replacing = true;
				c.getSource().getPlayerOrException().openMenu(new SimpleMenuProvider((id, inventory, p) -> new SellMenu(id, inventory, container), Component.literal("Sell")));
				replacing = false;
				return 1;
			}));
			for (String name : List.of("home", "sethome", "delhome")) {
				dispatcher.register(Commands.literal(name).requires(source -> open).then(Commands.argument("slot", StringArgumentType.word()).executes(c -> {
					String slot = StringArgumentType.getString(c, "slot");
					ServerPlayer player = c.getSource().getPlayerOrException();
					LOG.add("/" + name + " " + slot);
					if (name.equals("sethome")) {
						HOMES.put(slot, player.position());
					} else if (name.equals("delhome")) {
						HOMES.remove(slot);
					} else if (HOMES.containsKey(slot) && (mainHomeWorks || !slot.equals("1"))) {
						Vec3 to = HOMES.get(slot);
						player.teleportTo(to.x, to.y, to.z);
					}
					return 1;
				})));
			}
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (!LATER.isEmpty() && --due <= 0) {
				LATER.removeFirst().run();
			}
		});
	}

	static ItemStack stack(Item item, int count, String... lore) {
		ItemStack stack = new ItemStack(item, count);
		stack.set(DataComponents.LORE, new ItemLore(List.of(lore).stream().<Component>map(Component::literal).toList()));
		return stack;
	}

	private static ItemStack named(Item item, String name) {
		ItemStack stack = new ItemStack(item);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
		return stack;
	}

	private static void open(ServerPlayer player, String title, int rows, Map<Integer, ItemStack> items, OnClick onClick, Runnable onClose) {
		SimpleContainer container = new SimpleContainer(rows * 9);
		items.forEach(container::setItem);
		replacing = true;
		player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new Menu(rows == 6 ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x3, id, inventory, container, rows, title, onClick, onClose),
			Component.literal(title)));
		replacing = false;
	}

	private static Map<Integer, ItemStack> auctionPage(List<ItemStack> listings, int page) {
		Map<Integer, ItemStack> items = new HashMap<>(Map.of(47, named(Items.HOPPER, "Filter"), 49, named(Items.ANVIL, "Refresh")));
		for (int i = 0; i < 45 && page * 45 + i < listings.size(); i++) {
			items.put(i, listings.get(page * 45 + i));
		}
		if (page > 0) {
			items.put(45, named(Items.ARROW, "Previous"));
		}
		if (arrowStays || (page + 1) * 45 < listings.size()) {
			items.put(53, named(Items.ARROW, "Next"));
		}
		return items;
	}

	private static void auction(ServerPlayer player, List<ItemStack> all, int first) {
		List<ItemStack> listings = new ArrayList<>(all);
		int[] page = {first};
		open(player, "Auction (Page " + (first + 1) + ")", 6, auctionPage(listings, first), (p, slot, type) -> {
			Runnable show = () -> {
				Map<Integer, ItemStack> items = auctionPage(listings, page[0]);
				for (int i = 0; i < 54; i++) {
					((ChestMenu) p.containerMenu).getContainer().setItem(i, items.getOrDefault(i, ItemStack.EMPTY));
				}
			};
			int index = page[0] * 45 + slot;
			if (slot >= 45) {
				LOG.add("button " + slot);
				if (slot == 53 && (page[0] + 1) * 45 < listings.size()) {
					if (after == After.SAME) {
						page[0]++;
						show.run();
					} else {
						auction(p, listings, page[0] + 1);
					}
				}
			} else if (index < listings.size() && taken > 0 && LOG.contains("confirm")) {
				taken--;
				LOG.add("taken");
			} else if (index < listings.size()) {
				LOG.add("listing " + slot);
				ItemStack listing = listings.get(index);
				if (after == After.SAME) {
					listings.remove(index);
					show.run();
					p.getInventory().add(new ItemStack(listing.getItem(), listing.getCount()));
					return;
				}
				Map<Integer, ItemStack> confirm = Map.of(11, named(Items.RED_STAINED_GLASS_PANE, "CANCEL"), 13,
					confirmShows == null ? listing : confirmShows, 15, named(Items.LIME_STAINED_GLASS_PANE, "CONFIRM"));
				open(p, "Confirm Purchase", 3, confirm, (buyer, button, t) -> {
					if (button == 15) {
						LOG.add("confirm");
						if (after == After.LIST) {
							listings.remove(listing);
							auction(buyer, listings, 0);
						} else {
							buyer.closeContainer();
						}
						if (delivers) {
							buyer.getInventory().add(new ItemStack(listing.getItem(), listing.getCount()));
						}
					}
				}, null);
			}
		}, null);
	}

	private static void orders(ServerPlayer player) {
		open(player, "Orders (Page 1)", 6, Map.of(47, named(Items.HOPPER, "Filter"), 51, named(Items.CHEST, "Your Orders")), (p, slot, type) -> {
			if (slot == 51) {
				yourOrders(p);
			}
		}, null);
	}

	private static void yourOrders(ServerPlayer player) {
		Map<Integer, ItemStack> items = new HashMap<>();
		for (int slot = 0; slot < 54; slot++) {
			items.put(slot, named(slot < 18 ? Items.GRAY_STAINED_GLASS_PANE : Items.RED_STAINED_GLASS_PANE, " "));
		}
		for (int i = 0; i < ORDERED.size(); i++) {
			ItemStack order = ORDERED.get(i);
			items.put(i, stack(order.getItem(), 1, order.getCount() + " requested", "$ 22 each", order.getCount() + "/" + order.getCount() + " Delivered", "Order Completed"));
		}
		open(player, "Orders -> Your Orders", 6, items, (p, slot, type) -> {
			if (slot < ORDERED.size()) {
				ItemStack order = ORDERED.get(slot);
				// With the chest in front, the ordered item tells its state, or nobody could say which of two chests is the button.
				ItemStack shown = chest < 10 ? stack(order.getItem(), 1, "1/1 Delivered") : new ItemStack(order.getItem());
				open(p, "Orders -> Edit Order", 3, Map.of(10, shown, chest, named(Items.CHEST, "Collect")), (q, button, t) -> {
					if (button == chest) {
						collect(q, order);
					}
				}, () -> later(() -> orders(p)));
			}
		}, () -> later(() -> orders(player)));
	}

	private static void collect(ServerPlayer player, ItemStack order) {
		open(player, "Orders -> Collect Items", 6, Map.of(0, order.copy()), (p, slot, type) -> {
			if (slot == 0 && type == ClickType.QUICK_MOVE && ORDERED.remove(order)) {
				LOG.add("collect");
				p.getInventory().add(order.copy());
				p.containerMenu.getSlot(0).set(ItemStack.EMPTY);
			}
		}, null);
	}

	private static void later(Runnable run) {
		LATER.add(run);
		due = LAG;
	}

	/** Items can really be put in. The pane sells them, and closing the menu gives them back. */
	private static final class SellMenu extends ChestMenu {
		SellMenu(int id, Inventory inventory, SimpleContainer container) {
			super(MenuType.GENERIC_9x6, id, inventory, container, 6);
		}

		@Override
		public void clicked(int slot, int button, ClickType type, Player player) {
			if (slot != 53) {
				super.clicked(slot, button, type, player);
				return;
			}
			Map<String, Integer> sold = new TreeMap<>();
			for (int i = 0; i < 53; i++) {
				ItemStack stack = getContainer().removeItemNoUpdate(i);
				if (!stack.isEmpty()) {
					sold.merge(stack.getItem().toString(), stack.getCount(), Integer::sum);
				}
			}
			LOG.add("sold " + sold);
			((ServerPlayer) player).closeContainer();
		}

		@Override
		public void removed(Player player) {
			super.removed(player);
			getContainer().removeItemNoUpdate(53);
			clearContainer(player, getContainer());
		}
	}

	private static final class Menu extends ChestMenu {
		private final String title;
		private final OnClick onClick;
		private final Runnable onClose;
		private boolean leaving;

		Menu(MenuType<?> type, int id, Inventory inventory, SimpleContainer container, int rows, String title, OnClick onClick, Runnable onClose) {
			super(type, id, inventory, container, rows);
			this.title = title;
			this.onClick = onClick;
			this.onClose = onClose;
		}

		/** Nothing can be taken directly, like in plugin menus. */
		@Override
		public void clicked(int slot, int button, ClickType type, Player player) {
			if (slot >= 0 && slot < getRowCount() * 9) {
				leaving = true;
				onClick.click((ServerPlayer) player, slot, type);
				leaving = false;
			}
			if (player.containerMenu == this) {
				sendAllDataToRemote();
			}
		}

		@Override
		public void removed(Player player) {
			super.removed(player);
			if (!leaving) {
				if (!replacing) {
					LOG.add("closed " + title);
				}
				if (onClose != null) {
					onClose.run();
				}
			}
		}
	}
}
