package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Config.Mode;
import dev.autobuild.Fit.Status;
import dev.autobuild.Plan.Cell;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CrafterScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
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
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Makes the player's own clicks follow the schematic, step by step like the easy place of the Pawly client: it takes the right item at
 * once, refuses what does not belong there, crouches to place against chests, and sets repeaters, doors and the like with more clicks.
 * A block that the player's view already turns right is clicked at once. For any other, the player stands still and the game's own
 * movement packets tell the server a look at the clicked block, then the view that the block needs, then the click follows, and then
 * another look at the clicked block. The camera stays where it is.
 */
final class EasyPlace {
	/** What the server is told next. */
	private enum Step {
		LOOK, TURN, WAIT, CLICK
	}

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
		/** The view that the block needs, or null when a look at the clicked block will do. */
		Vec2 view;
		Step step = Step.LOOK;
		int waited;
		BlockState before;
		int sequence;
		int settings;
		int ticks;
		/** Of the builder, which checks the block itself. Null for the player's own clicks. */
		Runnable clicked;

		Job(Cell cell, Item item, BlockHitResult hit) {
			this.cell = cell;
			this.item = item;
			this.hit = hit;
			setting = cell.status == Status.CLICK;
		}
	}

	private static final int JOB_TICKS = 40;
	private static final int ANSWER_TICKS = 100;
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
	/** Clicked in this tick, and the server is still to be told the look at the clicked block. */
	private Job done;
	/** Where the player stood and looked at the last step. */
	private Vec3 toldEye;
	private Vec2 toldView;
	/** What the game sent in the last two ticks. The server may have only the older one. */
	private Vec2 sentView = Vec2.ZERO;
	private Vec2 sentBefore = Vec2.ZERO;
	private boolean clicking;
	private BlockPos clicked = BlockPos.ZERO;
	private CrafterScreen crafter;

	EasyPlace(Config config, Keys keys, Stock stock, BooleanSupplier allowed) {
		this.config = config;
		this.keys = keys;
		this.stock = stock;
		this.allowed = allowed;
	}

	/** Forgets the clicks that are not made yet. */
	void cancel() {
		if (isBusy()) {
			release(done != null ? done : jobs.getFirst());
			jobs.clear();
			done = null;
		}
	}

	/** The builder stays crouched between two blocks. In the other modes the player walks on. */
	private void release(Job last) {
		if (last.clicked == null || config.mode.get() != Mode.AUTO) {
			keys.release();
		}
	}

	void stop() {
		cancel();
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
		boolean crouching = keys.playerSneaks(player);
		boolean opens = !crouching && Clicks.opensOnClick(level, clicked, state);
		Status status = status(state, schematic.getBlockState(clicked));
		if (opens && status == Status.CLICK && isShown(clicked)) {
			// The game's own click sets it, unless that is already on its way.
			return isTaken(clicked);
		}
		if (Configs.Generic.EASY_PLACE_MODE.getBooleanValue() && isShown(clicked.relative(hit.getDirection()))) {
			hint("Turn off Easy Place in Litematica first. It changes what a click does");
			return true;
		}
		Job job = find(player, schematic, hit);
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
		if (!stock.has(player, job.item)) {
			if (!crouching) {
				hint("You have no " + new ItemStack(job.item).getItemName().getString());
			}
			return !crouching;
		}
		if (isTaken(job.cell.pos) || !allowed.getAsBoolean()) {
			return true;
		}
		if (!stock.grab(player, job.item)) {
			hint("Stop walking to take " + new ItemStack(job.item).getItemName().getString() + " out of your inventory");
			return !crouching;
		}
		boolean more = opens && job.cell.status == Status.MORE && job.cell.pos.equals(clicked);
		job.sneak = opens && !more;
		job.loose = crouching || more || job.item instanceof BucketItem || job.cell.wanted.getBlock() instanceof HopperBlock;
		if (job.loose || Stream.of(player.getRotationVector(), sentView, sentBefore).allMatch(view -> fits(player, job, view))) {
			crouched(player, job.sneak, () -> click(player, job, player.getRotationVector()));
			return true;
		}
		job.view = turn(player, job);
		if (job.view == null) {
			hint("This block does not fit with this click. Try another side or half of a block");
		} else if (jobs.size() < MOST_JOBS) {
			jobs.add(job);
			keys.stand(jobs.getFirst().sneak);
		}
		return true;
	}

	/** Places a block for the builder, with the item in the hand and the crosshair on point. False when no view gives the right block. */
	boolean place(LocalPlayer player, Cell cell, Click click, Runnable clicked) {
		Job job = new Job(cell, cell.item, hit(player, click));
		job.sneak = click.sneak();
		job.clicked = clicked;
		job.view = job.hit.getType() == HitResult.Type.BLOCK ? turn(player, job) : null;
		return job.view != null && jobs.add(job);
	}

	/** The server is still to be told something. */
	boolean isBusy() {
		return !jobs.isEmpty() || done != null;
	}

	private static BlockHitResult hit(LocalPlayer player, Click click) {
		Vec3 eye = player.getEyePosition();
		return player.level().clip(new ClipContext(eye, eye.add(click.look(player).scale(1.1)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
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

	/** Before the player moves. A click belongs here, because the server knows the view since the last tick. */
	void tick(LocalPlayer player) {
		sentBefore = sentView;
		sentView = new Vec2(player.xRotLast, player.yRotLast);
		sent.removeIf(job -> ++job.ticks > ANSWER_TICKS);
		setSlots();
		if (jobs.isEmpty() || mc.screen != null || !player.isAlive()) {
			cancel();
			return;
		}
		done = null;
		Job job = jobs.getFirst();
		Status status = status(player.level().getBlockState(job.cell.pos), job.cell.wanted);
		if (++job.ticks > JOB_TICKS) {
			hint("Stand still on the ground to place this block");
			jobs.removeFirst();
		} else if (status == Status.DONE || !job.setting && !stock.grab(player, job.item) || job.hit == null && !aim(player, job)) {
			jobs.removeFirst();
		} else if (job.step == Step.CLICK && isTold(player) && player.isShiftKeyDown() == job.sneak) {
			jobs.removeFirst();
			if (fits(player, job, toldView)) {
				if (!job.setting) {
					stock.showAgain(player);
					done = job;
				}
				click(player, job, toldView);
			}
		}
		Job current = done != null ? done : jobs.peekFirst();
		if (current != null) {
			keys.stand(current.sneak);
		} else {
			release(job);
		}
	}

	/** Finds a spot to click on, to set a block that stands. */
	private boolean aim(LocalPlayer player, Job job) {
		Click click = Clicks.find(player, job.cell, player.position(), player.getMainHandItem(), false, false, false);
		if (click == null) {
			hint("Click this block yourself to set it");
			return false;
		}
		job.hit = hit(player, click);
		// A gate turns around when it is opened from its other side.
		if (job.cell.wanted.getBlock() instanceof FenceGateBlock && job.cell.wanted.getValue(FenceGateBlock.FACING) == Direction.fromYRot(look(player, job).y).getOpposite()) {
			job.view = new Vec2(look(player, job).x, job.cell.wanted.getValue(FenceGateBlock.FACING).toYRot() + 5);
		}
		return true;
	}

	/** The game sends the player's position and view, or the view of the next step. */
	void sendView(LocalPlayer player, Runnable send) {
		Vec2 view = done != null ? look(player, done) : jobs.isEmpty() ? null : next(player, jobs.getFirst());
		if (view == null) {
			send.run();
			return;
		}
		// The short way around from the last view.
		Vec2 near = new Vec2(view.x, player.yRotLast + Mth.wrapDegrees(view.y - player.yRotLast));
		withView(player, near, send);
		if (done == null) {
			toldView = near;
			toldEye = player.getEyePosition();
			Job job = jobs.getFirst();
			job.step = !isTold(player) ? Step.LOOK : switch (job.step) {
				case LOOK -> job.view != null ? Step.TURN : Step.CLICK;
				case TURN -> {
					job.waited = 1;
					yield usesHead(job.cell.wanted) ? Step.WAIT : Step.CLICK;
				}
				case WAIT -> ++job.waited < Builder.FACING_TICKS ? Step.WAIT : Step.CLICK;
				case CLICK -> Step.CLICK;
			};
		}
	}

	/** The view of this step. It starts again when anything changed since the last one, and is null while the player still moves. */
	private Vec2 next(LocalPlayer player, Job job) {
		if (job.hit == null || !isStill(player) || !sees(player, job)) {
			job.step = Step.LOOK;
			return null;
		}
		if (job.step == Step.CLICK || job.step != Step.LOOK && !isTold(player)) {
			job.step = Step.LOOK;
		}
		return job.step == Step.LOOK ? look(player, job) : job.view;
	}

	/** Pistons, observers and the like turn with the player's head, which follows the view one tick later on the server. On an uneven connection, Pawly's single tick is too short for that. Only up and down is known at once. */
	private static boolean usesHead(BlockState wanted) {
		return wanted.hasProperty(BlockStateProperties.ORIENTATION)
			|| wanted.getOptionalValue(BlockStateProperties.FACING).filter(side -> side.getAxis().isHorizontal()).isPresent();
	}

	/** The last step reached the server, and the player has not moved since. */
	private boolean isTold(LocalPlayer player) {
		return player.xRotLast == toldView.x && player.yRotLast == toldView.y && player.getEyePosition().distanceToSqr(toldEye) < 1.0E-8;
	}

	private static boolean isStill(LocalPlayer player) {
		Vec3 speed = player.getDeltaMovement();
		// Gravity pulls all the time.
		return speed.horizontalDistanceSqr() < 1.0E-4 && Math.abs(speed.y) < 0.09 && (player.onGround() || player.getAbilities().flying);
	}

	private static Vec2 look(LocalPlayer player, Job job) {
		Vec3 look = job.hit.getLocation().subtract(player.getEyePosition());
		return new Vec2(Clicks.pitch(look), Clicks.yaw(look));
	}

	/** The clicked side is still in sight and in reach. */
	private static boolean sees(LocalPlayer player, Job job) {
		Vec3 eye = player.getEyePosition();
		Vec2 look = look(player, job);
		BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(player.calculateViewVector(look.x, look.y).scale(player.blockInteractionRange())),
			ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(job.hit.getBlockPos()) && hit.getDirection() == job.hit.getDirection();
	}

	/** The smallest turn that gives the right block, or null. It tries 16 ways around, as signs have, each level, down and up. */
	private Vec2 turn(LocalPlayer player, Job job) {
		// A rider and a free camera send their view another way.
		if (player.isPassenger() || mc.getCameraEntity() != player) {
			return null;
		}
		Vec2 look = look(player, job);
		List<Vec2> views = new ArrayList<>();
		for (float pitch : new float[] {look.x, 5, 55, -55}) {
			views.add(new Vec2(pitch, look.y));
			for (int part = 0; part < 16; part++) {
				views.add(new Vec2(pitch, look.y + Mth.wrapDegrees(part * 22.5F + 5 - look.y)));
			}
		}
		return views.stream().sorted(Comparator.comparingDouble(look::distanceToSqr)).filter(view -> fits(player, job, view)).findFirst().orElse(null);
	}

	private static boolean fits(LocalPlayer player, Job job, Vec2 view) {
		return Clicks.gives(player, job.cell, player.position(), job.hit, player.getMainHandItem(), job.sneak, view.y, view.x);
	}

	/** Crouches for this one click only. */
	private static void crouched(LocalPlayer player, boolean crouch, Runnable click) {
		Input own = player.input.keyPresses;
		if (!crouch || own.shift()) {
			click.run();
			return;
		}
		player.input.keyPresses = new Input(own.forward(), own.backward(), own.left(), own.right(), own.jump(), true, own.sprint());
		player.connection.send(new ServerboundPlayerInputPacket(player.input.keyPresses));
		try {
			click.run();
		} finally {
			player.input.keyPresses = own;
			player.connection.send(new ServerboundPlayerInputPacket(own));
		}
	}

	private void click(LocalPlayer player, Job job, Vec2 view) {
		int last = sequence();
		job.before = player.level().getBlockState(job.cell.pos);
		clicking = true;
		try {
			withView(player, view, () -> {
				if (!Clicks.use(player, job.hit) && job.item instanceof BucketItem && mc.gameMode.useItem(player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success) {
					player.swing(InteractionHand.MAIN_HAND);
				}
			});
		} finally {
			clicking = false;
		}
		job.sequence = sequence();
		if (job.sequence > last) {
			AutoBuild.debug("Easy place: clicked for {}, told view {} / {}, camera {} / {}", job.cell.wanted, view.y, view.x, player.getYRot(), player.getXRot());
			job.ticks = 0;
			if (job.clicked != null) {
				job.clicked.run();
			} else {
				sent.add(job);
			}
		}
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
		AutoBuild.debug("Easy place: {}", message);
		mc.gui.setOverlayMessage(Component.literal(message), false);
	}
}
