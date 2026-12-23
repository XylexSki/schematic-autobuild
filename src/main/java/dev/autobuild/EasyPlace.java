package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Fit.Status;
import dev.autobuild.Plan.Cell;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.util.Comparator;
import java.util.stream.StreamSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The player looks at a missing block of a schematic and presses use. This takes the right item, really turns the camera until the
 * block faces the right way, clicks, and turns back.
 */
final class EasyPlace {
	private static final int JOB_TICKS = 100;
	private static final int BACK_TICKS = 20;
	/** As long as the game itself waits between two clicks of a held key. */
	private static final int AGAIN_TICKS = 4;
	private static final int HINT_RANGE = 4;

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Keys keys;
	private final Aim aim;
	private final Stock stock;
	private Cell cell;
	private Click click;
	private Vec3 from;
	private boolean placed;
	private float yaw;
	private float pitch;
	/** From the first block until the player lets go, the game itself must not use the key. */
	private boolean holding;
	private int wait;

	EasyPlace(Config config, Keys keys, Aim aim, Stock stock) {
		this.config = config;
		this.keys = keys;
		this.aim = aim;
		this.stock = stock;
	}

	boolean isBusy() {
		return cell != null;
	}

	void stop() {
		if (cell != null || holding) {
			cell = null;
			holding = false;
			stock.cancel();
			aim.stop();
			keys.release();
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
		boolean asked = cell != null && keys.takeUse();
		if (!asked) {
			cell = null;
		}
		return asked;
	}

	void start(LocalPlayer player) {
		holding = true;
		wait = 0;
		click = null;
		placed = false;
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
			if (cell == null && !keys.takeUse()) {
				stop();
				return;
			}
			keys.use(false);
		}
		if (cell == null || stock.tick()) {
			return;
		}
		if (mc.screen != null || !player.isAlive()) {
			stop();
		} else if (placed) {
			aim.look(player, yaw, pitch, config.facingSpeed.lo());
			if (++wait >= AGAIN_TICKS && (aim.left(player) < 1 || wait > BACK_TICKS)) {
				cell = null;
				aim.stop();
			}
		} else {
			place(player);
		}
	}

	private void place(LocalPlayer player) {
		cell.status = Fit.status(player.level().getBlockState(cell.pos), cell.wanted);
		if (cell.status != Status.EMPTY && cell.status != Status.MORE || ++wait > JOB_TICKS) {
			giveUp("");
			return;
		}
		if (!stock.hold(player, cell.item)) {
			return;
		}
		boolean sneak = player.isShiftKeyDown();
		if (click == null && Clicks.click(player, cell, sneak)) {
			// It already was right.
			done();
			return;
		}
		if (click == null || from.distanceTo(player.position()) > 0.05) {
			from = player.position();
			click = Clicks.find(player, cell, from, player.getMainHandItem(), sneak);
			if (click == null) {
				giveUp(hint(player));
				return;
			}
		}
		keys.sneak(click.sneak());
		boolean turned = Fit.hasDirection(cell.wanted);
		if (aim.at(player, click, turned ? config.facingSpeed.lo() : 1, turned ? Builder.FACING_TICKS : 0)) {
			if (Clicks.click(player, cell, click.sneak())) {
				done();
			} else {
				click = null;
			}
		}
	}

	private void done() {
		placed = true;
		wait = 0;
		letGo();
	}

	/** All keys but use, which the player may still hold for the next block. */
	private void letGo() {
		keys.release();
		keys.use(false);
	}

	private void giveUp(String message) {
		mc.gui.setOverlayMessage(Component.literal(message), false);
		cell = null;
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

	/** Tells where to stand when no view from here gives the right direction. */
	private String hint(LocalPlayer player) {
		WorldGround ground = new WorldGround(player);
		BlockPos feet = player.blockPosition();
		ItemStack stack = player.getMainHandItem();
		return StreamSupport.stream(BlockPos.withinManhattan(feet, HINT_RANGE, 1, HINT_RANGE).spliterator(), false).map(BlockPos::immutable)
			.filter(pos -> !Double.isNaN(ground.floor(pos.getX(), pos.getY(), pos.getZ())))
			.sorted(Comparator.comparingDouble(pos -> pos.distSqr(feet)))
			.filter(pos -> Clicks.find(player, cell, new Vec3(pos.getX() + 0.5, ground.floor(pos.getX(), pos.getY(), pos.getZ()), pos.getZ() + 0.5), stack, false) != null)
			.findFirst().map(pos -> "This block only gets the right direction from another spot. Stand at " + pos.toShortString())
			.orElse("No spot near you gives this block the right direction");
	}
}
