package dev.autobuild;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Brings the right item into the player's hand, one human-paced action at a time. */
final class Stock {
	private record Step(int delay, BooleanSupplier action) {
	}

	private static final int HOTBAR = Inventory.getSelectionSize();

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Random random;
	private final Deque<Step> steps = new ArrayDeque<>();
	private InventoryScreen screen;
	private int waited;

	Stock(Config config, Random random) {
		this.config = config;
		this.random = random;
	}

	boolean has(LocalPlayer player, Item item) {
		return player.hasInfiniteMaterials() || find(player, stack -> stack.is(item)) >= 0;
	}

	/** The first inventory slot with such a stack, or -1. The hotbar comes first. */
	static int find(LocalPlayer player, Predicate<ItemStack> fits) {
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			if (fits.test(player.getInventory().getItem(slot))) {
				return slot;
			}
		}
		return -1;
	}

	static int count(LocalPlayer player, Item item) {
		int count = 0;
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			ItemStack stack = player.getInventory().getItem(slot);
			count += stack.is(item) ? stack.getCount() : 0;
		}
		return count;
	}

	/** The inventory screen that this class opened itself. */
	boolean ownsScreen() {
		return screen != null && mc.screen == screen;
	}

	/** Does the next waiting action. Returns true while there is something to do. */
	boolean tick() {
		if (screen != null && mc.screen != screen) {
			// The player closed it. The game puts back what the cursor held.
			cancel();
		}
		if (!steps.isEmpty() && ++waited > steps.getFirst().delay) {
			waited = 0;
			if (!steps.removeFirst().action.getAsBoolean()) {
				cancel();
			}
		}
		return !steps.isEmpty();
	}

	void cancel() {
		steps.clear();
		waited = 0;
		if (ownsScreen()) {
			screen.onClose();
		}
		screen = null;
	}

	/** Returns true when the item is in the main hand. Otherwise it starts to fetch it. */
	boolean hold(LocalPlayer player, Item item) {
		return hold(player, item, stack -> stack.is(item));
	}

	/** For stacks that the item alone does not describe, such as potions. */
	boolean hold(LocalPlayer player, Item item, Predicate<ItemStack> fits) {
		if (fits.test(player.getMainHandItem())) {
			return true;
		}
		Inventory inventory = player.getInventory();
		int slot = find(player, fits);
		if (slot >= 0 && slot < HOTBAR) {
			select(player, slot);
		} else if (slot < 0 && player.hasInfiniteMaterials()) {
			int free = slotToFill(inventory);
			steps.add(new Step(inventoryWait(), () -> {
				ItemStack stack = new ItemStack(item);
				inventory.setItem(free, stack);
				mc.gameMode.handleCreativeModeItemAdd(stack, InventoryMenu.USE_ROW_SLOT_START + free);
				return true;
			}));
			select(player, free);
		} else if (slot >= 0) {
			int free = slotToFill(inventory);
			move(player, item, slot, InventoryMenu.USE_ROW_SLOT_START + free, free);
			select(player, free);
		}
		return false;
	}

	/** Takes the item into the hand at once, without a screen. False when it is missing, or when the player walks and it is not in the hotbar. */
	boolean grab(LocalPlayer player, Item item) {
		Inventory inventory = player.getInventory();
		int slot = player.getMainHandItem().is(item) ? inventory.getSelectedSlot() : find(player, stack -> stack.is(item));
		if (slot < 0 && player.hasInfiniteMaterials()) {
			slot = slotToFill(inventory);
			inventory.setItem(slot, new ItemStack(item));
			mc.gameMode.handleCreativeModeItemAdd(new ItemStack(item), InventoryMenu.USE_ROW_SLOT_START + slot);
		} else if (slot >= HOTBAR) {
			if (player.input.getMoveVector().lengthSquared() > 0 || player.input.keyPresses.jump()) {
				return false;
			}
			int free = slotToFill(inventory);
			click(player, slot, free, ClickType.SWAP);
			slot = free;
		}
		if (slot >= 0) {
			inventory.setSelectedSlot(slot);
		}
		return slot >= 0;
	}

	/** Changes to another hotbar slot and back, as Pawly does before it clicks with another view. */
	void showAgain(LocalPlayer player) {
		Inventory inventory = player.getInventory();
		int slot = inventory.getSelectedSlot();
		mc.gameMode.ensureHasSentCarriedItem();
		inventory.setSelectedSlot(IntStream.range(0, HOTBAR).filter(other -> !inventory.getItem(other).is(inventory.getItem(slot).getItem())).findFirst().orElse((slot + 1) % HOTBAR));
		mc.gameMode.ensureHasSentCarriedItem();
		inventory.setSelectedSlot(slot);
		mc.gameMode.ensureHasSentCarriedItem();
	}

	/** Refills an empty off hand. Returns true when it started. */
	boolean refillTotem(LocalPlayer player) {
		if (!player.getOffhandItem().isEmpty() || player.hasInfiniteMaterials()) {
			return false;
		}
		int slot = find(player, stack -> stack.is(Items.TOTEM_OF_UNDYING));
		if (slot >= 0) {
			move(player, Items.TOTEM_OF_UNDYING, slot, InventoryMenu.SHIELD_SLOT, Inventory.SLOT_OFFHAND);
		}
		return slot >= 0;
	}

	private void select(LocalPlayer player, int slot) {
		if (player.getInventory().getSelectedSlot() == slot) {
			return;
		}
		int half = Builder.ticks(config.hotbarDelay.sample(random) / 2);
		steps.add(new Step(half, () -> {
			player.getInventory().setSelectedSlot(slot);
			return true;
		}));
		steps.add(new Step(Builder.ticks(config.hotbarDelay.sample(random) / 2), () -> true));
	}

	private void move(LocalPlayer player, Item item, int from, int toMenuSlot, int toButton) {
		int fromMenuSlot = from < HOTBAR ? InventoryMenu.USE_ROW_SLOT_START + from : from;
		steps.add(new Step(0, () -> {
			screen = new InventoryScreen(player);
			mc.setScreen(screen);
			return ownsScreen();
		}));
		int open = Builder.ticks(config.openWait.sample(random));
		if (config.clickSwaps.get()) {
			steps.add(new Step(open, () -> player.getInventory().getItem(from).is(item) && click(player, fromMenuSlot, 0, ClickType.PICKUP)));
			steps.add(new Step(inventoryWait(), () -> click(player, toMenuSlot, 0, ClickType.PICKUP)));
			steps.add(new Step(inventoryWait(), () -> player.inventoryMenu.getCarried().isEmpty() || click(player, fromMenuSlot, 0, ClickType.PICKUP)));
		} else {
			steps.add(new Step(open, () -> player.getInventory().getItem(from).is(item) && click(player, fromMenuSlot, toButton, ClickType.SWAP)));
		}
		steps.add(new Step(inventoryWait(), () -> {
			screen.onClose();
			screen = null;
			return true;
		}));
	}

	private boolean click(LocalPlayer player, int slot, int button, ClickType type) {
		mc.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, slot, button, type, player);
		return true;
	}

	private int inventoryWait() {
		return Builder.ticks(config.inventorySpeed.sample(random));
	}

	/** An empty slot, else one with blocks. Tools are only moved when there is nothing else. */
	private static int slotToFill(Inventory inventory) {
		int blocks = -1;
		for (int slot = 0; slot < HOTBAR; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty()) {
				return slot;
			}
			if (stack.getItem() instanceof BlockItem) {
				blocks = slot;
			}
		}
		return blocks >= 0 ? blocks : inventory.getSelectedSlot();
	}
}
