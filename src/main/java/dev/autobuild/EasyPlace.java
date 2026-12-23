package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Clicks.Turned;
import dev.autobuild.Config.View;
import dev.autobuild.Fit.Status;
import dev.autobuild.Plan.Cell;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.util.Comparator;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * The player looks at a missing block of a schematic and presses use. This takes the right item, turns the camera until the block
 * faces the right way, clicks, and turns back. When no real view from here is right, the camera stays, and only the server is told
 * the view that the block needs, until it has answered the click.
 */
final class EasyPlace {
	private static final int JOB_TICKS = 100;
	private static final int BACK_TICKS = 20;
	/** As long as the game itself waits between two clicks of a held key. */
	private static final int AGAIN_TICKS = 4;
	/** Impatient clicks after a block still belong to it. The game would put another block there. */
	private static final int REST_TICKS = 6;
	/** For a connection or server that hangs. */
	private static final int ANSWER_TICKS = 60;
	/** A block that the server takes back may still come this much later. */
	private static final int LATE_TICKS = 40;
	private static final int SLOW_TICKS = 12;
	private static final int TRIES = 3;
	/** One block taken back may have another reason, such as somebody standing there. */
	private static final int REFUSALS = 2;
	private static final int HINT_RANGE = 4;

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Keys keys;
	private final Aim aim;
	private final Stock stock;
	private final Consumer<String> chat;
	private Cell cell;
	private Click click;
	/** The click with a view that the player does not have. */
	private Turned turned;
	/** What the server is told as the player's view, or null for the real one. */
	private Vec2 view;
	/** How many ticks the server has been told view. */
	private int told;
	/** How often the server turned the player away from view. */
	private int denied;
	private Vec3 from;
	private boolean placed;
	/** What was there before the click, until the server has answered. Null when that does not matter. */
	private BlockState before;
	private int answered;
	/** Whether the player really looks at what is clicked. Some servers take no other clicks. */
	private boolean real;
	/** How many clicks in a row that were not real the server took back. */
	private int refusals;
	/** Whether the camera has to turn back. */
	private boolean aimed;
	private float yaw;
	private float pitch;
	/** From the first block until the player lets go, the game itself must not use the key. */
	private boolean holding;
	/** The player clicked again while a block was on its way. */
	private boolean again;
	private int rest;
	private int wait;

	EasyPlace(Config config, Keys keys, Aim aim, Stock stock, Consumer<String> chat) {
		this.config = config;
		this.keys = keys;
		this.aim = aim;
		this.stock = stock;
		this.chat = chat;
	}

	boolean isBusy() {
		return cell != null;
	}

	/** What the game has to send as the player's view in this tick, or null for the real one. */
	Vec2 view() {
		return view;
	}

	void stop() {
		if (cell != null || holding) {
			cell = null;
			turned = null;
			view = null;
			holding = false;
			again = false;
			stock.cancel();
			aim.stop();
			keys.release();
		}
	}

	/**
	 * The server puts the player somewhere, and the game replies with position and view. That reply must not take back the told view.
	 * When the server itself sets another view, that one counts, and it is told again from the start.
	 */
	void corrected(LocalPlayer player, boolean turns, Runnable answer) {
		Vec2 real = player.getRotationVector();
		player.setYRot(view.y);
		player.setXRot(view.x);
		answer.run();
		float newYaw = player.getYRot();
		float newPitch = player.getXRot();
		boolean same = Math.abs(Mth.wrapDegrees(newYaw - view.y)) < 0.1 && Math.abs(newPitch - view.x) < 0.1;
		AutoBuild.debug("Easy place: the server corrected the player, its view is {} / {}, told was {} / {}", newYaw, newPitch, view.y, view.x);
		Builder.toldView(player);
		if (!same) {
			denied++;
		}
		if (same || !turns) {
			player.setYRot(real.y + newYaw - view.y);
			player.setXRot(real.x + newPitch - view.x);
		}
	}

	/** Whether the player just asked for a block. The caller then checks whether that is allowed. */
	boolean isAsked(LocalPlayer player) {
		if (!config.easyPlace.get() || mc.screen != null || cell != null || !player.mayBuild() || player.isSpectator() || player.isUsingItem()) {
			return false;
		}
		ItemStack held = player.getMainHandItem();
		if (!held.isEmpty() && !(held.getItem() instanceof BlockItem)) {
			// Food, pearls and tools keep working.
			return false;
		}
		cell = lookedAt(player);
		boolean asked = cell != null && (keys.takeUse() | again);
		again = false;
		if (!asked) {
			cell = null;
		}
		return asked;
	}

	void start(LocalPlayer player) {
		holding = true;
		rest = 0;
		wait = 0;
		denied = 0;
		click = null;
		turned = null;
		placed = false;
		aimed = false;
		yaw = player.getYRot();
		pitch = player.getXRot();
		if (Configs.Generic.EASY_PLACE_MODE.getBooleanValue()) {
			giveUp("Turn off Easy Place in Litematica first");
		} else if (!stock.has(player, cell.item)) {
			giveUp("You have no " + new ItemStack(cell.item).getItemName().getString());
		}
	}

	void tick(LocalPlayer player) {
		if (holding) {
			if (cell != null) {
				// The game would place the block its own way.
				again |= keys.takeClicks();
			} else if (keys.takeUse()) {
				rest = 0;
			} else if (++rest > REST_TICKS) {
				stop();
				return;
			}
			keys.use(false);
		}
		// The game sends the view after this, so it counts from the next tick on.
		told = view != null && player.yRotLast == view.y && player.xRotLast == view.x ? told + 1 : 0;
		if (cell == null || stock.tick()) {
			return;
		}
		if (mc.screen != null || !player.isAlive()) {
			stop();
		} else if (!placed) {
			place(player);
		} else if (before != null) {
			check(player);
		} else {
			if (aimed) {
				aim.look(player, yaw, pitch, config.facingSpeed.lo());
			}
			if (++wait >= AGAIN_TICKS && (!aimed || aim.left(player) < 1 || wait > BACK_TICKS)) {
				cell = null;
				aim.stop();
			}
		}
	}

	private void place(LocalPlayer player) {
		BlockState now = player.level().getBlockState(cell.pos);
		cell.status = Fit.status(now, cell.wanted);
		if (cell.status != Status.EMPTY && cell.status != Status.MORE) {
			giveUp("");
			return;
		}
		if (++wait > JOB_TICKS) {
			giveUp(turned == null && click == null ? "" : "The server did not take the right view in time");
			return;
		}
		if (!stock.hold(player, cell.item)) {
			return;
		}
		if (denied >= TRIES) {
			denied = 0;
			turned = null;
			saferView(View.CAMERA, "This server turned your view back.");
		}
		boolean sneak = player.isShiftKeyDown();
		boolean exact = Fit.hasDirection(cell.wanted);
		BlockHitResult hit = click == null && turned == null ? Clicks.crosshair(player, cell, sneak) : null;
		if (hit != null) {
			// It already is right.
			real = true;
			if (!exact || aim.held() >= holdTicks()) {
				Clicks.use(player, hit);
				done(player, exact, now);
				return;
			}
			if (tells() && !player.isPassenger()) {
				// But the player just turned, and the server does not know this view yet.
				from = player.position();
				turned = new Turned(hit, sneak, player.getRotationVector());
			}
		}
		if (click == null && turned == null || from.distanceTo(player.position()) > 0.05) {
			from = player.position();
			click = turned != null ? null : Clicks.find(player, cell, from, player.getMainHandItem(), sneak);
			turned = click != null || mode() == View.REAL ? null
				: Clicks.findTurned(player, cell, player.getMainHandItem(), sneak, turned == null ? player.getRotationVector() : turned.view());
			if (click == null && turned == null) {
				giveUp(hint(player));
				return;
			}
			real = click != null;
		}
		keys.sneak(turned != null ? turned.sneak() : click.sneak());
		view = turned != null && tells() ? turned.view() : null;
		boolean clicked;
		if (view != null) {
			if (told < holdTicks() || player.getLastSentInput().shift() != turned.sneak()) {
				return;
			}
			clicked = Clicks.click(player, cell, turned);
		} else if (turned != null) {
			aimed = true;
			aim.look(player, turned.view().y, turned.view().x, config.facingSpeed.lo());
			if (aim.left(player) >= 1 || aim.held() < holdTicks() || player.getLastSentInput().shift() != turned.sneak()) {
				return;
			}
			clicked = Clicks.click(player, cell, new Turned(turned.hit(), turned.sneak(), player.getRotationVector()));
		} else {
			aimed = true;
			if (!aim.at(player, click, exact ? config.facingSpeed.lo() : 1, exact ? holdTicks() : 0)) {
				return;
			}
			clicked = Clicks.click(player, cell, click.sneak());
		}
		if (clicked) {
			done(player, exact, now);
		} else {
			click = null;
			turned = null;
		}
	}

	private void done(LocalPlayer player, boolean exact, BlockState was) {
		placed = true;
		wait = 0;
		answered = 0;
		AutoBuild.debug("Easy place: clicked for {} with {}, told view {}, camera {} / {}, told for {} ticks, ping {} ms, server {}", cell.wanted, mode(),
			view == null ? "none" : view.y + " / " + view.x, player.getYRot(), player.getXRot(), told, ping(player), player.connection.serverBrand());
		if (exact) {
			before = was;
			if (view == null && tells()) {
				// The player may look away before the server has seen the click.
				view = player.getRotationVector();
			}
		} else {
			before = null;
			letGo();
		}
	}

	/** Some servers look at the view only some time after the click, so it stays until they have answered. Then compares what they made of it. */
	private void check(LocalPlayer player) {
		BlockState now = player.level().getBlockState(cell.pos);
		boolean open = mc.level.getBlockStatePredictionHandler().serverVerifiedStates.containsKey(cell.pos.asLong());
		answered = open ? 0 : answered + 1;
		if (++wait < ANSWER_TICKS && (open || now == before && answered < LATE_TICKS)) {
			return;
		}
		boolean refused = now == before;
		boolean wrong = now.getBlock() == cell.wanted.getBlock() && Fit.status(now, cell.wanted) == Status.WRONG && !Fit.isLoneHalfChest(now, cell.wanted);
		AutoBuild.debug("Easy place: the server has {} after {} ticks, wanted {}", now, wait, cell.wanted);
		before = null;
		wait = Math.min(wait, AGAIN_TICKS);
		view = null;
		letGo();
		if (!real) {
			refusals = refused ? refusals + 1 : 0;
		}
		if (refused || wrong) {
			// Without Debug too, to find out what a server does.
			AutoBuild.LOG.info("Easy place: {} became {} with {}, real view {}, server {}", cell.wanted, now, mode(), real, player.connection.serverBrand());
		}
		if (refused) {
			again = false;
			if (real) {
				chat.accept("The server took this block back. You may not be allowed to build here");
			} else if (refusals < REFUSALS) {
				chat.accept("The server took this block back. Press use again");
			} else {
				refusals = 0;
				saferView(View.REAL, "The server took this block back again. It seems to take only clicks on what you really look at, or you may not build here.");
				mc.gui.setOverlayMessage(Component.literal(hint(player)), false);
			}
		} else if (wrong) {
			again = false;
			saferView(View.values()[Math.min(mode().ordinal() + 1, View.REAL.ordinal())], "The server turned this block the wrong way. Break it and press use again.");
		}
	}

	private void saferView(View next, String problem) {
		if (mc.hasSingleplayerServer() || next.ordinal() <= mode().ordinal()) {
			chat.accept(problem);
			return;
		}
		config.easyView.set(next);
		config.save();
		chat.accept(problem + " Easy place on servers is now \"" + next + "\", you can change that in the menu");
	}

	private View mode() {
		return mc.hasSingleplayerServer() ? View.QUICK : config.easyView.get();
	}

	/** Whether only the server gets the view. Otherwise the camera turns. */
	private boolean tells() {
		return mode() == View.QUICK || mode() == View.SLOW;
	}

	private int holdTicks() {
		return mode() == View.QUICK || mode() == View.REAL ? Builder.FACING_TICKS : SLOW_TICKS;
	}

	private static int ping(LocalPlayer player) {
		PlayerInfo info = player.connection.getPlayerInfo(player.getUUID());
		return info == null ? -1 : info.getLatency();
	}

	/** All keys but use, which the player may still hold for the next block. */
	private void letGo() {
		keys.release();
		keys.use(false);
	}

	private void giveUp(String message) {
		mc.gui.setOverlayMessage(Component.literal(message), false);
		cell = null;
		view = null;
		again = false;
		aim.stop();
		letGo();
	}

	/** The first missing block of a schematic on the line of sight. Hoppers do not turn with the player, so they are left to the game. */
	private Cell lookedAt(LocalPlayer player) {
		Level schematic = SchematicWorldHandler.getSchematicWorld();
		if (schematic == null) {
			return null;
		}
		Vec3 eye = player.getEyePosition();
		Vec3 far = eye.add(player.getViewVector(1).scale(player.blockInteractionRange()));
		BlockHitResult hit = player.level().clip(new ClipContext(eye, far, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		Cell found = BlockGetter.traverseBlocks(eye, hit.getLocation().add(hit.getLocation().subtract(eye).normalize().scale(0.01)), schematic, (world, pos) -> {
			BlockState wanted = world.getBlockState(pos);
			if (wanted.isAir() || Fit.isSecondHalf(wanted) || !Fit.hasItem(wanted)) {
				return null;
			}
			Cell here = new Cell(pos.immutable(), wanted);
			here.status = Fit.status(player.level().getBlockState(pos), wanted);
			return here.status == Status.MORE || here.status == Status.EMPTY && !Clicks.isFloating(player.level(), pos) ? here : null;
		}, world -> null);
		return found == null || found.wanted.getBlock() instanceof HopperBlock ? null : found;
	}

	/** Tells where to stand, or what is missing, when no click from here gives the right block. */
	private String hint(LocalPlayer player) {
		WorldGround ground = new WorldGround(player);
		BlockPos feet = player.blockPosition();
		ItemStack stack = player.getMainHandItem();
		return StreamSupport.stream(BlockPos.withinManhattan(feet, HINT_RANGE, HINT_RANGE, HINT_RANGE).spliterator(), false).map(BlockPos::immutable)
			.filter(pos -> !Double.isNaN(ground.floor(pos.getX(), pos.getY(), pos.getZ())))
			.sorted(Comparator.comparingDouble(pos -> pos.distSqr(feet)))
			.filter(pos -> Clicks.find(player, cell, new Vec3(pos.getX() + 0.5, ground.floor(pos.getX(), pos.getY(), pos.getZ()), pos.getZ() + 0.5), stack, false) != null)
			.findFirst().map(pos -> "This block cannot be placed from here. Stand at " + pos.toShortString())
			.orElseGet(() -> "This block " + whyNot(player, stack));
	}

	private String whyNot(LocalPlayer player, ItemStack stack) {
		Vec2 own = player.getRotationVector();
		Turned any = Clicks.findTurned(player, cell, stack, false, own);
		if (any == null || any.view().equals(own)) {
			return Clicks.whyNot(player.level(), cell);
		}
		float pitch = any.view().x;
		return "only faces the right way when you " + (pitch < -45 ? "stand lower and look up at it" : pitch > 45 ? "stand higher and look down at it"
			: "look " + Direction.fromYRot(any.view().y).getName() + " at it");
	}
}
