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
	/** Shown on the confirm page instead of the listed price. */
	static volatile String confirmPrice;
	static volatile boolean delivers = true;
	/** False for a world without the commands of a server. */
	static volatile boolean open = true;
	/** The page behind the closed one opens this many ticks later. */
	private static final int LAG = 6;
	private static final List<Runnable> LATER = new ArrayList<>();
	private static int due;

	private FakeMarket() {
	}

	static void reset() {
		LOG.clear();
		LISTINGS.clear();
		ORDERED.clear();
		HOMES.clear();
		mainHomeWorks = true;
		confirmPrice = null;
		delivers = true;
		open = true;
	}

	static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> {
			dispatcher.register(Commands.literal("ah").requires(source -> open).then(Commands.argument("search", StringArgumentType.greedyString()).executes(c -> {
				String search = StringArgumentType.getString(c, "search");
				LOG.add("/ah " + search);
				auction(c.getSource().getPlayerOrException(), LISTINGS.getOrDefault(search, List.of()));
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
				c.getSource().getPlayerOrException().openMenu(new SimpleMenuProvider((id, inventory, p) -> new SellMenu(id, inventory, container), Component.literal("Sell")));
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
		player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new Menu(rows == 6 ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x3, id, inventory, container, rows, title, onClick, onClose),
			Component.literal(title)));
	}

	private static void auction(ServerPlayer player, List<ItemStack> listings) {
		Map<Integer, ItemStack> items = new HashMap<>(Map.of(47, named(Items.HOPPER, "Filter"), 49, named(Items.ANVIL, "Refresh"), 53, named(Items.ARROW, "Next")));
		for (int i = 0; i < listings.size(); i++) {
			items.put(i, listings.get(i));
		}
		open(player, "Auction (Page 1)", 6, items, (p, slot, type) -> {
			if (slot < listings.size()) {
				LOG.add("listing " + slot);
				ItemStack listing = listings.get(slot);
				Map<Integer, ItemStack> confirm = Map.of(11, named(Items.RED_STAINED_GLASS_PANE, "CANCEL"), 13,
					confirmPrice == null ? listing : stack(listing.getItem(), listing.getCount(), confirmPrice), 15, named(Items.LIME_STAINED_GLASS_PANE, "CONFIRM"));
				open(p, "Confirm Purchase", 3, confirm, (buyer, button, t) -> {
					if (button == 15) {
						LOG.add("confirm");
						buyer.closeContainer();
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
				open(p, "Orders -> Edit Order", 3, Map.of(10, new ItemStack(order.getItem()), 13, named(Items.CHEST, "Collect")), (q, button, t) -> {
					if (button == 13) {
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
				LOG.add("closed " + title);
				if (onClose != null) {
					onClose.run();
				}
			}
		}
	}
}
