package dev.autobuild;

import dev.autobuild.Fit.Status;
import dev.autobuild.Plan.Cell;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.ComposterBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DragonEggBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Finds where to look and click so that Minecraft's own placement rules give the wanted block. Nothing is worked out from
 * the facing: every spot the player can really see is tried with the rotation it needs, and the game says what it would place.
 */
public final class Clicks {
	/** Look at point and click. With jump set, look along it from the start, jump, and click in the air to build below yourself. */
	public record Click(Vec3 point, boolean sneak, Vec3 jump) {
		/** From the eyes to the point, for a player who crouches as planned. */
		Vec3 look(LocalPlayer player) {
			return point.subtract(player.position().add(0, player.getEyeHeight(sneak ? Pose.CROUCHING : Pose.STANDING), 0));
		}
	}

	/** Click at hit while the server believes that the player has this view (x is the pitch, y the yaw). */
	record Turned(BlockHitResult hit, boolean sneak, Vec2 view) {
	}

	private static final double JUMP_HEIGHT = 1.2;
	/** Never the exact middle: there, a tiny error would flip a door hinge or a slab half. */
	private static final double[] SPOTS = {0.45, 0.2, 0.8};
	/** Clicks near an edge give a flatter angle, which some turned blocks need. */
	private static final double[] EDGE_SPOTS = {0.45, 0.07, 0.93};
	/** Nobody clicks the same spot twice. Small enough to stay on the same half of the face. */
	private static final double SCATTER = 0.04;

	private Clicks() {
	}

	/** The best click for a player standing at feet, or null. */
	public static Click find(LocalPlayer player, Cell cell, Vec3 feet, ItemStack stack, boolean preferSneak) {
		boolean mustStand = cell.status == Status.CLICK || player.getAbilities().flying;
		Click click = findWith(player, cell, feet, stack, preferSneak && !mustStand);
		return click != null || mustStand ? click : findWith(player, cell, feet, stack, !preferSneak);
	}

	private static Click findWith(LocalPlayer player, Cell cell, Vec3 feet, ItemStack stack, boolean sneak) {
		Vec3 eye = feet.add(0, player.getEyeHeight(sneak ? Pose.CROUCHING : Pose.STANDING), 0);
		if (eye.distanceToSqr(Vec3.atCenterOf(cell.pos)) > Mth.square(player.blockInteractionRange() + 1.8) || isUnsupported(player.level(), cell)) {
			return null;
		}
		Click click = findAt(player, cell, feet, eye, stack, sneak, SPOTS);
		return click == null && Fit.hasDirection(cell.wanted) ? findAt(player, cell, feet, eye, stack, sneak, EDGE_SPOTS) : click;
	}

	private static Click findAt(LocalPlayer player, Cell cell, Vec3 feet, Vec3 eye, ItemStack stack, boolean sneak, double[] spots) {
		Click click = findOn(player, cell, feet, eye, stack, sneak, cell.pos, null, spots);
		if (click != null || cell.status == Status.CLICK) {
			return click;
		}
		for (Direction side : Direction.values()) {
			click = findOn(player, cell, feet, eye, stack, sneak, cell.pos.relative(side), side.getOpposite(), spots);
			if (click != null) {
				return click;
			}
		}
		return null;
	}

	/** Tries spots on one block, on one face or, when face is null, on all of them. */
	private static Click findOn(LocalPlayer player, Cell cell, Vec3 feet, Vec3 eye, ItemStack stack, boolean sneak, BlockPos target, Direction face, double[] spots) {
		Level level = player.level();
		BlockState state = level.getBlockState(target);
		if (state.isAir() || !sneak && cell.status != Status.CLICK && opensOnClick(level, target, state)) {
			return null;
		}
		for (AABB box : state.getShape(level, target, CollisionContext.of(player)).toAabbs()) {
			for (Direction side : Direction.values()) {
				if (face != null && side != face) {
					continue;
				}
				for (double u : spots) {
					for (double v : spots) {
						Vec3 point = spot(box, side, u, v).add(target.getX(), target.getY(), target.getZ());
						if (canClick(player, cell, feet, eye, stack, sneak, target, side, point)) {
							double scatterU = (player.getRandom().nextDouble() * 2 - 1) * SCATTER;
							double scatterV = (player.getRandom().nextDouble() * 2 - 1) * SCATTER;
							Vec3 near = spot(box, side, u + scatterU, v + scatterV).add(target.getX(), target.getY(), target.getZ());
							return new Click(canClick(player, cell, feet, eye, stack, sneak, target, side, near) ? near : point, sneak, null);
						}
					}
				}
			}
		}
		return null;
	}

	private static boolean canClick(LocalPlayer player, Cell cell, Vec3 feet, Vec3 eye, ItemStack stack, boolean sneak, BlockPos target, Direction side, Vec3 point) {
		Vec3 look = point.subtract(eye);
		if (look.dot(side.getUnitVec3()) >= 0) {
			return false;
		}
		BlockHitResult hit = hit(player, eye, point);
		return hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(target) && hit.getDirection() == side
			&& gives(player, cell, feet, hit, stack, sneak, yaw(look), pitch(look));
	}

	/** What the player sees when looking from eye at point, or null when that is out of reach. */
	private static BlockHitResult hit(LocalPlayer player, Vec3 eye, Vec3 point) {
		Vec3 look = point.subtract(eye);
		return look.length() > player.blockInteractionRange() - 0.05 ? null
			: player.level().clip(new ClipContext(eye, point.add(look.normalize().scale(0.05)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
	}

	/**
	 * A click from here with any view, tried first with this one, or null. For blocks that no real view from here turns the right way.
	 * It clicks a face that the player sees. If none fits, it clicks the free space itself, as Litematica's Easy Place does.
	 */
	static Turned findTurned(LocalPlayer player, Cell cell, ItemStack stack, boolean preferSneak, Vec2 first) {
		// shortcut: the game sends no view of ours while riding or with a free camera, so those only get real views.
		if (player.isPassenger() || Minecraft.getInstance().getCameraEntity() != player || isUnsupported(player.level(), cell)) {
			return null;
		}
		for (boolean sneak : player.getAbilities().flying ? new boolean[] {false} : new boolean[] {preferSneak, !preferSneak}) {
			Vec3 eye = player.position().add(0, player.getEyeHeight(sneak ? Pose.CROUCHING : Pose.STANDING), 0);
			for (List<BlockHitResult> hits : List.of(faces(player, cell.pos, eye), space(player, cell.pos, eye))) {
				for (Vec2 view : views(first)) {
					for (BlockHitResult hit : hits) {
						if (gives(player, cell, player.position(), hit, stack, sneak, view.y, view.x)) {
							return new Turned(hit, sneak, view);
						}
					}
				}
			}
		}
		return null;
	}

	/** Spots on the blocks around pos that the player can click to place something there. */
	private static List<BlockHitResult> faces(LocalPlayer player, BlockPos pos, Vec3 eye) {
		List<BlockHitResult> hits = new ArrayList<>();
		for (Direction side : Direction.values()) {
			BlockPos target = pos.relative(side.getOpposite());
			for (AABB box : player.level().getBlockState(target).getShape(player.level(), target, CollisionContext.of(player)).toAabbs()) {
				for (double u : SPOTS) {
					for (double v : SPOTS) {
						BlockHitResult hit = hit(player, eye, spot(box, side, u, v).add(target.getX(), target.getY(), target.getZ()));
						if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(target) && hit.getDirection() == side) {
							hits.add(hit);
						}
					}
				}
			}
		}
		return hits;
	}

	/** Spots in the free space at pos that the player sees, as clicks on each of its sides. */
	private static List<BlockHitResult> space(LocalPlayer player, BlockPos pos, Vec3 eye) {
		List<BlockHitResult> hits = new ArrayList<>();
		for (int corner = 0; corner < 8; corner++) {
			Vec3 point = Vec3.atLowerCornerOf(pos).add((corner & 1) == 0 ? 0.2 : 0.8, (corner & 2) == 0 ? 0.2 : 0.8, (corner & 4) == 0 ? 0.2 : 0.8);
			BlockHitResult seen = hit(player, eye, point);
			if (seen != null && (seen.getType() == HitResult.Type.MISS || seen.getBlockPos().equals(pos))) {
				for (Direction side : Direction.values()) {
					hits.add(new BlockHitResult(point, side, pos, false));
				}
			}
		}
		return hits;
	}

	/** This view, then all that a block can tell apart: 16 ways around, as signs have, each level, up and down. The nearest side comes first. */
	private static List<Vec2> views(Vec2 first) {
		List<Vec2> views = new ArrayList<>(List.of(first));
		for (int part = 0; part < 4; part++) {
			for (int pitch : new int[] {0, -75, 75}) {
				for (int side = 0; side < 4; side++) {
					views.add(new Vec2(pitch, Math.round(first.y / 90) * 90 + side * 90 + part * 22.5F));
				}
			}
		}
		return views;
	}

	/** The click for the block space the player stands in, or null. */
	public static Click findBelow(LocalPlayer player, Cell cell, Vec3 feet, ItemStack stack) {
		Vec3 top = feet.add(0, JUMP_HEIGHT, 0);
		if (cell.status == Status.CLICK || isUnsupported(player.level(), cell)
			|| !player.level().noCollision(player, player.getDimensions(Pose.STANDING).makeBoundingBox(feet.add(0, 0.01, 0)).expandTowards(0, JUMP_HEIGHT, 0))) {
			return null;
		}
		for (boolean sneak : new boolean[] {false, true}) {
			Vec3 eye = top.add(0, player.getEyeHeight(sneak ? Pose.CROUCHING : Pose.STANDING), 0);
			for (Direction side : Direction.Plane.HORIZONTAL) {
				// Almost straight down, but still clearly towards one side.
				Vec3 look = new Vec3(side.getStepX() * 0.1, -1, side.getStepZ() * 0.1);
				BlockHitResult hit = player.level().clip(new ClipContext(eye, eye.add(look.scale(4)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
				if (hit.getType() == HitResult.Type.BLOCK && gives(player, cell, top, hit, stack, sneak, yaw(look), pitch(look))) {
					return new Click(hit.getLocation(), sneak, look);
				}
			}
		}
		return null;
	}

	private static Vec3 spot(AABB box, Direction side, double u, double v) {
		return switch (side.getAxis()) {
			case X -> new Vec3(side == Direction.EAST ? box.maxX : box.minX, Mth.lerp(u, box.minY, box.maxY), Mth.lerp(v, box.minZ, box.maxZ));
			case Y -> new Vec3(Mth.lerp(u, box.minX, box.maxX), side == Direction.UP ? box.maxY : box.minY, Mth.lerp(v, box.minZ, box.maxZ));
			case Z -> new Vec3(Mth.lerp(u, box.minX, box.maxX), Mth.lerp(v, box.minY, box.maxY), side == Direction.SOUTH ? box.maxZ : box.minZ);
		};
	}

	/** Asks the game what this click would place, for a player at feet with this rotation, and compares it with the plan. */
	public static boolean gives(LocalPlayer player, Cell cell, Vec3 feet, BlockHitResult hit, ItemStack stack, boolean sneak, float yaw, float pitch) {
		if (cell.status == Status.CLICK) {
			return !sneak && hit.getBlockPos().equals(cell.pos);
		}
		Level level = player.level();
		if (!(stack.getItem() instanceof BlockItem item) || !sneak && opensOnClick(level, hit.getBlockPos(), level.getBlockState(hit.getBlockPos()))) {
			return false;
		}
		float oldYaw = player.getYRot();
		float oldPitch = player.getXRot();
		Input oldInput = player.input.keyPresses;
		AABB oldBox = player.getBoundingBox();
		AABB body = player.getDimensions(sneak ? Pose.CROUCHING : Pose.STANDING).makeBoundingBox(feet);
		BlockState result;
		try {
			player.setYRot(yaw);
			player.setXRot(pitch);
			player.input.keyPresses = new Input(false, false, false, false, false, sneak, false);
			player.setBoundingBox(body);
			BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit);
			context = context.canPlace() ? item.updatePlacementContext(context) : null;
			result = context != null && context.getClickedPos().equals(cell.pos) ? item.getPlacementState(context) : null;
		} finally {
			player.setYRot(oldYaw);
			player.setXRot(oldPitch);
			player.input.keyPresses = oldInput;
			player.setBoundingBox(oldBox);
		}
		if (result == null || !Fit.isStep(level.getBlockState(cell.pos), cell.wanted, result, Fit.isChestPartnerPlaced(level, cell.pos, cell.wanted))) {
			return false;
		}
		// The game looks entities up by section, so it can miss a player who is only imagined at feet.
		VoxelShape shape = result.getCollisionShape(level, cell.pos).move(cell.pos);
		return !Shapes.joinIsNotEmpty(shape, Shapes.create(body.deflate(1.0E-4)), BooleanOp.AND);
	}

	private static boolean isUnsupported(Level level, Cell cell) {
		return cell.wanted.getBlock() instanceof FallingBlock && FallingBlock.isFree(level.getBlockState(cell.pos.below()));
	}

	/** Blocks that react to a right click, so the player has to crouch to place something on them. */
	private static boolean opensOnClick(Level level, BlockPos pos, BlockState state) {
		return state.hasBlockEntity() || state.getMenuProvider(level, pos) != null || switch (state.getBlock()) {
			case DoorBlock b -> true;
			case TrapDoorBlock b -> true;
			case FenceGateBlock b -> true;
			case ButtonBlock b -> true;
			case LeverBlock b -> true;
			case DiodeBlock b -> true;
			case RedStoneWireBlock b -> true;
			case NoteBlock b -> true;
			case CakeBlock b -> true;
			case CandleBlock b -> true;
			case CandleCakeBlock b -> true;
			case ComposterBlock b -> true;
			case FlowerPotBlock b -> true;
			case DragonEggBlock b -> true;
			case RespawnAnchorBlock b -> true;
			case SweetBerryBushBlock b -> true;
			default -> false;
		};
	}

	/** Tells the player why no click works, and what would help. */
	public static String whyNot(Level level, Cell cell) {
		if (isUnsupported(level, cell)) {
			return "needs a block below it, or it would fall";
		}
		if (!cell.wanted.canSurvive(level, cell.pos)) {
			return "needs a supporting block first";
		}
		if (isFloating(level, cell.pos)) {
			return "has no block next to it to click on";
		}
		if (!level.isUnobstructed(cell.wanted, cell.pos, CollisionContext.empty())) {
			return "has something standing in its place";
		}
		boolean high = cell.wanted.getOptionalValue(BlockStateProperties.HALF).orElse(null) == Half.TOP
			|| cell.wanted.getOptionalValue(BlockStateProperties.SLAB_TYPE).orElse(null) == SlabType.TOP;
		if (high && isEmpty(level, cell.pos.above()) && Direction.Plane.HORIZONTAL.stream().allMatch(side -> isEmpty(level, cell.pos.relative(side)))) {
			return "needs a block beside or above it, because it hangs from the top";
		}
		Direction.Axis axis = cell.wanted.getOptionalValue(BlockStateProperties.AXIS).orElse(null);
		if (axis != null && isEmpty(level, cell.pos.relative(axis.getPositive())) && isEmpty(level, cell.pos.relative(axis.getNegative()))) {
			return "needs a block on its " + axis.getPositive().getName() + " or " + axis.getNegative().getName() + " side to click on";
		}
		return Fit.hasDirection(cell.wanted) ? "needs a place to stand from where it faces the right way" : "cannot be reached on foot";
	}

	/** Clicks with the item in hand when the crosshair is right for this block. False when something moved in between. */
	static boolean click(LocalPlayer player, Cell cell, boolean sneak) {
		BlockHitResult hit = crosshair(player, cell, sneak);
		if (hit != null) {
			use(player, hit);
		}
		return hit != null;
	}

	/** What the crosshair is on, or null when a click there would not give the wanted block. */
	static BlockHitResult crosshair(LocalPlayer player, Cell cell, boolean sneak) {
		Minecraft mc = Minecraft.getInstance();
		mc.gameRenderer.pick(1);
		return mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
			&& gives(player, cell, player.position(), hit, player.getMainHandItem(), sneak, player.getYRot(), player.getXRot()) ? hit : null;
	}

	/** Clicks as planned when it still is right. The server has to know the view already. */
	static boolean click(LocalPlayer player, Cell cell, Turned turned) {
		Vec2 view = turned.view();
		if (!gives(player, cell, player.position(), turned.hit(), player.getMainHandItem(), turned.sneak(), view.y, view.x)) {
			return false;
		}
		withView(player, view, () -> use(player, turned.hit()));
		return true;
	}

	static void use(LocalPlayer player, BlockHitResult hit) {
		if (Minecraft.getInstance().gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit) instanceof InteractionResult.Success success
			&& success.swingSource() == InteractionResult.SwingSource.CLIENT) {
			player.swing(InteractionHand.MAIN_HAND);
		}
	}

	/** Runs something as if the player had this view. */
	public static void withView(LocalPlayer player, Vec2 view, Runnable action) {
		Vec2 real = player.getRotationVector();
		try {
			player.setYRot(view.y);
			player.setXRot(view.x);
			action.run();
		} finally {
			player.setYRot(real.y);
			player.setXRot(real.x);
		}
	}

	/** No click can put a block here. */
	static boolean isFloating(Level level, BlockPos pos) {
		return isEmpty(level, pos) && isAlone(level, pos);
	}

	/** Something around that a support can be clicked on. Grass and flowers would only be replaced. */
	static boolean isHeld(Level level, BlockPos pos) {
		return Arrays.stream(Direction.values()).map(pos::relative).anyMatch(side -> !isEmpty(level, side) && !level.getBlockState(side).canBeReplaced());
	}

	/** Nothing around that could be clicked on. */
	static boolean isAlone(Level level, BlockPos pos) {
		return Arrays.stream(Direction.values()).allMatch(side -> isEmpty(level, pos.relative(side)));
	}

	private static boolean isEmpty(Level level, BlockPos pos) {
		return level.getBlockState(pos).getShape(level, pos).isEmpty();
	}

	public static float yaw(Vec3 look) {
		return (float) (Mth.atan2(look.z, look.x) * Mth.RAD_TO_DEG) - 90;
	}

	public static float pitch(Vec3 look) {
		return (float) -(Mth.atan2(look.y, look.horizontalDistance()) * Mth.RAD_TO_DEG);
	}
}
