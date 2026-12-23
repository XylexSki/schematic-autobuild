package dev.autobuild;

import java.util.Set;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;

/** Decides what /sell may take. Selling cannot be undone, so when in doubt an item stays. */
final class Junk {
	/** Useful or worth a lot, although the game calls them common. */
	private static final Set<Item> KEEP = Set.of(Items.ENDER_PEARL, Items.FIREWORK_ROCKET, Items.END_CRYSTAL, Items.SHULKER_SHELL, Items.NETHERITE_SCRAP,
		Items.ANCIENT_DEBRIS, Items.OBSIDIAN, Items.ARROW);
	/** Servers write the worth of an item on it, so these do not make it special. */
	private static final Set<DataComponentType<?>> HARMLESS = Set.of(DataComponents.LORE, DataComponents.CUSTOM_DATA, DataComponents.TOOLTIP_DISPLAY);

	private Junk() {
	}

	/** Plain things that come in stacks. False for tools, armor, food, potions, filled buckets, shulker boxes, and everything named, enchanted, rare or valuable. */
	static boolean isPlain(ItemStack stack) {
		return !stack.isEmpty() && stack.getMaxStackSize() > 1 && !stack.has(DataComponents.FOOD) && !stack.has(DataComponents.CONSUMABLE)
			&& stack.getRarity() == Rarity.COMMON && !KEEP.contains(stack.getItem()) && !stack.is(ItemTags.BEACON_PAYMENT_ITEMS)
			&& !(stack.getItem() instanceof BlockItem item && item.getBlock().defaultBlockState().is(BlockTags.BEACON_BASE_BLOCKS))
			&& HARMLESS.containsAll(stack.getComponentsPatch().entrySet().stream().map(entry -> entry.getKey()).toList());
	}

	/** Whether the build can do without this whole stack, when the player has this many of the item. */
	static boolean isJunk(ItemStack stack, int count, Plan plan, Item support) {
		return isPlain(stack) && !stack.is(support) && count - stack.getCount() >= plan.stillNeeded(stack.getItem());
	}
}
