package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Fit.Status;
import dev.autobuild.Plan.Cell;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CrafterScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.CrafterMenu;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Makes the player's own clicks follow the schematic. It takes the right item, refuses what does not belong there, crouches to place
 * against chests, and sets repeaters, doors and the like with more clicks. When a block needs another view than the player has, the
 * camera stays, and the game's own movement packets tell the server that view until the click.
 */
final class EasyPlace {
	/** What the player clicked, until the server has answered. */
	private static final class Job {
		final Cell cell;
		final Item item;
		/** The block already stands, and more clicks set it. */
		final boolean setting;
		BlockHitResult hit;
		/** The clicked block would open otherwise. */
		boolean sneak;
		/** The game decides how the block turns out. */
		boolean loose;
		boolean planned;
		/** The view that the block needs, or null when it does not matter. */
		Vec2 view;
		BlockState before;
		int sequence;
		int settings;
		int ticks;

		Job(Cell cell, Item item, BlockHitResult hit) {
			this.cell = cell;
			this.item = item;
			this.hit = hit;
			setting = cell.status == Status.CLICK;
		}
	}

	private static final int JOB_TICKS = 100;
	private static final int MOST_JOBS = 8;
	/** As many as a note block has notes. */
	private static final int MOST_SETTINGS = 25;
	/** These do something on their own, like all that is eaten, thrown or drawn. */
	private static final Set<Item> USED = Set.of(Items.ENDER_PEARL, Items.ENDER_EYE, Items.FISHING_ROD, Items.WRITABLE_BOOK, Items.WRITTEN_BOOK,
		Items.FLINT_AND_STEEL, Items.BONE_MEAL, Items.SHEARS, Items.GLASS_BOTTLE, Items.HONEYCOMB);

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Keys keys;
	private final Stock stock;
	private final BooleanSupplier allowed;
	private final Deque<Job> jobs = new ArrayDeque<>();
	/** Clicked, but the server has not answered. */
	private final List<Job> sent = new ArrayList<>();
	/** The view that the server has, and for how many ticks. */
	private Vec2 sentView = Vec2.ZERO;
	private int known;
	private boolean clicking;
	private BlockPos clicked = BlockPos.ZERO;
	private CrafterScreen crafter;

	EasyPlace(Config config, Keys keys, Stock stock, BooleanSupplier allowed) {
		this.config = config;
		this.keys = keys;
		this.stock = stock;
		this.allowed = allowed;
	}

	void stop() {
		if (!jobs.isEmpty()) {
			jobs.clear();
			stock.cancel();
			keys.release();
		}
		sent.clear();
	}

	/** The game is about to click hit. True when it must not, because this does it or refuses it. */
	boolean takes(LocalPlayer player, BlockHitResult hit) {
		if (clicking) {
			return false;
		}
		clicked = hit.getBlockPos();
		Level schematic = SchematicWorldHandler.getSchematicWorld();
		ItemStack held = player.getMainHandItem();
		if (!config.easyPlace.get() || schematic == null || !player.mayBuild() || hasUse(held) || held.isEmpty() && hasUse(player.getOffhandItem())) {
			return false;
		}
		Level level = player.level();
		BlockState state = level.getBlockState(clicked);
		boolean crouching = player.isShiftKeyDown();
		boolean opens = !crouching && Clicks.opensOnClick(level, clicked, state);
		Status status = status(state, schematic.getBlockState(clicked));
		boolean set = opens && status == Status.CLICK && isShown(clicked);
		Job job = set ? setting(clicked, schematic.getBlockState(clicked)) : find(player, schematic, hit);
		if (job == null) {
			if (crouching || opens && (status != Status.DONE || state.getMenuProvider(level, clicked) != null)) {
				return false;
			}
			BlockPos pos = opens ? clicked : new BlockPlaceContext(player, InteractionHand.MAIN_HAND, held, hit).getClickedPos();
			BlockState wanted = schematic.getBlockState(pos);
			if (!isShown(pos) || !wanted.isAir() && item(wanted) == Items.AIR) {
				return false;
			}
			hint("The schematic has nothing to place here. Crouch to click anyway");
			return true;
		}
		if (!set && !stock.has(player, job.item)) {
			if (!crouching) {
				hint("You have no " + new ItemStack(job.item).getItemName().getString());
			}
			return !crouching;
		}
		if (isTaken(job.cell.pos) || jobs.size() >= MOST_JOBS || !allowed.getAsBoolean()) {
			return true;
		}
		boolean again = opens && !set && job.cell.pos.equals(clicked);
		job.sneak = opens && !set && !again;
		job.loose = crouching || again || job.item instanceof BucketItem || job.cell.wanted.getBlock() instanceof HopperBlock;
		jobs.add(job);
		if (jobs.size() == 1) {
			work(player);
		}
		return true;
	}

	private static Job setting(BlockPos pos, BlockState wanted) {
		Cell cell = new Cell(pos, wanted);
		cell.status = Status.CLICK;
		return new Job(cell, cell.item, null);
	}

	/** The block of the schematic that this click can place, or null. */
	private Job find(LocalPlayer player, Level schematic, BlockHitResult hit) {
		Level level = player.level();
		BlockPos on = hit.getBlockPos();
		BlockState planned = schematic.getBlockState(on);
		if (level.getBlockState(on).is(planned.getBlock()) && isWet(planned) && !isWet(level.getBlockState(on)) && isShown(on) && stock.has(player, Items.WATER_BUCKET)) {
			return new Job(new Cell(on, planned), Items.WATER_BUCKET, hit);
		}
		for (BlockPos pos : List.of(on, on.relative(hit.getDirection()))) {
			BlockState wanted = schematic.getBlockState(pos);
			Item item = item(wanted);
			Cell cell = new Cell(pos, wanted);
			cell.status = status(level.getBlockState(pos), wanted);
			if (item != Items.AIR && (cell.status == Status.EMPTY || cell.status == Status.MORE) && isShown(pos)
				&& new BlockPlaceContext(player, InteractionHand.MAIN_HAND, new ItemStack(item), hit).getClickedPos().equals(pos)) {
				return new Job(cell, item, hit);
			}
		}
		return null;
	}

	void tick(LocalPlayer player) {
		Vec2 now = new Vec2(player.xRotLast, player.yRotLast);
		known = now.equals(sentView) ? known + 1 : 0;
		sentView = now;
		sent.removeIf(job -> ++job.ticks > JOB_TICKS);
		setSlots();
		if (jobs.isEmpty() || stock.tick()) {
			return;
		}
		if (mc.screen != null || !player.isAlive() || ++jobs.getFirst().ticks > JOB_TICKS) {
			stop();
		} else {
			work(player);
		}
	}

	private void work(LocalPlayer player) {
		while (!jobs.isEmpty()) {
			Job job = jobs.getFirst();
			if (!job.setting && !stock.hold(player, job.item)) {
				return;
			}
			if (!job.planned && !plan(player, job)) {
				hint(job.setting ? "Click this block yourself to set it" : "This block does not fit with this click. Try another side or half of a block");
			} else {
				if (job.view != null && !job.view.equals(player.getRotationVector())) {
					// The server would see the player walk another way than the view says.
					keys.stand(job.sneak);
				} else if (job.sneak) {
					keys.sneak(true);
				}
				if (!isReady(player, job)) {
					return;
				}
				if (!click(player, job)) {
					job.planned = false;
					return;
				}
			}
			jobs.removeFirst();
			keys.release();
		}
	}

	/** Finds the view for this click. False when no view gives the right block. */
	private boolean plan(LocalPlayer player, Job job) {
		if (job.setting) {
			Click click = Clicks.find(player, job.cell, player.position(), player.getMainHandItem(), false);
			if (click == null) {
				return false;
			}
			Vec3 look = click.look(player);
			Vec3 eye = player.getEyePosition();
			job.hit = player.level().clip(new ClipContext(eye, eye.add(look.scale(1.1)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
			// A gate turns around when it is opened from its other side.
			boolean gate = job.cell.wanted.getBlock() instanceof FenceGateBlock;
			job.view = new Vec2(Clicks.pitch(look), gate ? job.cell.wanted.getValue(FenceGateBlock.FACING).toYRot() + 5 : Clicks.yaw(look));
		} else if (!job.loose) {
			Vec2 view = views(player).stream().filter(any -> fits(player, job, any)).findFirst().orElse(null);
			if (view == null) {
				return false;
			}
			job.view = Fit.hasDirection(job.cell.wanted) ? view : null;
		}
		job.planned = true;
		return true;
	}

	/** The player's own view, then all that a block can tell apart: 16 ways around, as signs have, each level, down and up. The nearest side comes first. */
	private List<Vec2> views(LocalPlayer player) {
		Vec2 own = player.getRotationVector();
		List<Vec2> views = new ArrayList<>(List.of(own));
		if (tellsView(player)) {
			for (int part = 0; part < 4; part++) {
				for (int pitch : new int[] {5, 75, -75}) {
					for (int side : new int[] {5, 95, -85, 185}) {
						views.add(new Vec2(pitch, Math.round(own.y / 90) * 90 + side + part * 22.5F));
					}
				}
			}
		}
		return views;
	}

	private static boolean fits(LocalPlayer player, Job job, Vec2 view) {
		return Clicks.gives(player, job.cell, player.position(), job.hit, player.getMainHandItem(), job.sneak, view.y, view.x);
	}

	/** A rider and a free camera send their view another way. */
	private boolean tellsView(LocalPlayer player) {
		return !player.isPassenger() && mc.getCameraEntity() == player;
	}

	/** The server has to know how the player stands and looks before the click. */
	private boolean isReady(LocalPlayer player, Job job) {
		boolean shift = player.getLastSentInput().shift();
		return (job.setting ? !shift : shift || !job.sneak)
			&& (job.view == null || !tellsView(player) || job.view.equals(sentView) && (job.setting || known >= Builder.FACING_TICKS - 1));
	}

	/** False when something moved in between, and nothing was clicked. */
	private boolean click(LocalPlayer player, Job job) {
		int last = sequence();
		job.before = player.level().getBlockState(job.cell.pos);
		clicking = true;
		try {
			withView(player, job.view == null ? player.getRotationVector() : job.view, () -> {
				if (job.item instanceof BucketItem) {
					if (mc.gameMode.useItem(player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success) {
						player.swing(InteractionHand.MAIN_HAND);
					}
				} else if (job.loose || fits(player, job, player.getRotationVector())) {
					Clicks.use(player, job.hit);
				}
			});
		} finally {
			clicking = false;
		}
		job.sequence = sequence();
		if (job.sequence == last) {
			return false;
		}
		AutoBuild.debug("Easy place: clicked for {}, told view {}, camera {} / {}", job.cell.wanted, job.view == null ? "none" : job.view.y + " / " + job.view.x,
			player.getYRot(), player.getXRot());
		job.ticks = 0;
		sent.add(job);
		return true;
	}

	private int sequence() {
		return mc.level.getBlockStatePredictionHandler().currentSequence();
	}

	/** The server has handled all clicks up to this one, and the world shows what it made of them. */
	void answered(int sequence) {
		for (Job job : List.copyOf(sent)) {
			if (job.sequence <= sequence) {
				sent.remove(job);
				check(job);
			}
		}
	}

	private void check(Job job) {
		BlockState now = mc.level.getBlockState(job.cell.pos);
		Status status = status(now, job.cell.wanted);
		AutoBuild.debug("Easy place: the server has {}, wanted {}", now, job.cell.wanted);
		if (now == job.before) {
			hint(job.setting ? "The server did not let this block be set" : "The server took this block back");
		} else if (job.loose) {
			return;
		} else if (status == Status.WRONG && !Fit.isLoneHalfChest(now, job.cell.wanted)) {
			hint("The server turned this block another way");
		} else if (status == Status.CLICK && job.settings < MOST_SETTINGS) {
			Job setting = setting(job.cell.pos, job.cell.wanted);
			setting.settings = job.settings + 1;
			jobs.add(setting);
		}
	}

	/** Lets the game send the player's position and view, or the view that a block needs. */
	void sendView(LocalPlayer player, Runnable send) {
		if (jobs.isEmpty() || jobs.getFirst().view == null) {
			send.run();
		} else {
			withView(player, jobs.getFirst().view, send);
		}
	}

	private static void withView(LocalPlayer player, Vec2 view, Runnable action) {
		Vec2 own = player.getRotationVector();
		try {
			player.setYRot(view.y);
			player.setXRot(view.x);
			action.run();
		} finally {
			player.setYRot(own.y);
			player.setXRot(own.x);
		}
	}

	/** When the player opens a crafter of the schematic, its slots are closed as planned, once. */
	private void setSlots() {
		if (mc.screen == crafter) {
			return;
		}
		crafter = mc.screen instanceof CrafterScreen screen ? screen : null;
		Level schematic = SchematicWorldHandler.getSchematicWorld();
		if (crafter != null && config.easyPlace.get() && schematic != null && schematic.getBlockEntity(clicked) instanceof CrafterBlockEntity wanted) {
			CrafterMenu menu = crafter.getMenu();
			for (int slot = 0; slot < CrafterBlockEntity.CONTAINER_SIZE; slot++) {
				boolean open = !wanted.isSlotDisabled(slot);
				if (menu.isSlotDisabled(slot) == open) {
					menu.setSlotState(slot, open);
					mc.gameMode.handleSlotStateChanged(slot, menu.containerId, open);
				}
			}
		}
	}

	private boolean isTaken(BlockPos pos) {
		return Stream.concat(jobs.stream(), sent.stream()).anyMatch(job -> job.cell.pos.equals(pos));
	}

	/** Whether the player sees this part of a schematic. */
	private static boolean isShown(BlockPos pos) {
		return Configs.Visuals.ENABLE_RENDERING.getBooleanValue() && Configs.Visuals.ENABLE_SCHEMATIC_RENDERING.getBooleanValue()
			&& DataManager.getRenderLayerRange().isPositionWithinRange(pos)
			&& DataManager.getSchematicPlacementManager().getAllPlacementsTouchingChunk(pos).stream()
				.anyMatch(part -> part.getPlacement().isEnabled() && part.getPlacement().isRenderingEnabled() && part.getBox().containsPos(pos));
	}

	/** The item that makes this block, or air. */
	private static Item item(BlockState state) {
		if (state.getBlock() instanceof LiquidBlock && state.getFluidState().isSource()) {
			return state.getFluidState().getType().getBucket();
		}
		return Fit.hasItem(state) ? state.getBlock().asItem() : Items.AIR;
	}

	/** Also sees notes and levers, which the builder does not set. */
	private static Status status(BlockState now, BlockState wanted) {
		Status status = Fit.status(now, wanted);
		boolean set = !(now.getBlock() instanceof NoteBlock) || status != Status.DONE || now.getValue(NoteBlock.NOTE).equals(wanted.getValue(NoteBlock.NOTE));
		set &= !(now.getBlock() instanceof LeverBlock) || status != Status.DONE || now.getValue(LeverBlock.POWERED).equals(wanted.getValue(LeverBlock.POWERED));
		return set ? status : Status.CLICK;
	}

	private static boolean isWet(BlockState state) {
		return state.getOptionalValue(BlockStateProperties.WATERLOGGED).orElse(false);
	}

	private static boolean hasUse(ItemStack stack) {
		return stack.getUseAnimation() != ItemUseAnimation.NONE || stack.getItem() instanceof ProjectileItem || USED.contains(stack.getItem());
	}

	private void hint(String message) {
		mc.gui.setOverlayMessage(Component.literal(message), false);
	}
}
