package dev.autobuild;

import dev.autobuild.Clicks.Click;
import java.util.Random;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Turns the player's camera a bit every tick. The rotation is real: the server gets the same one the player sees. */
public final class Aim {
	private static final float SAME = 0.05F;
	/** Nobody looks exactly along an axis or straight up or down. */
	private static final float OFF_AXIS = 0.3F;
	private static final float MAX_PITCH = 90 - OFF_AXIS;
	/** A hand starts slowly and slows down before it stops. */
	private static final double SPEED_UP = 0.5;
	private static final double BRAKE = 0.7;
	private static final double LAST_STEP = 1.5;
	private static final double MAX_BEND = 14;
	/** Degrees per tick of a flick, at Facing speed 1. */
	public static final double FLICK = 90;
	private static final double FLICK_BRAKE = 0.9;

	private final Config config;
	private final Random random;
	private boolean active;
	private float fromYaw;
	private float fromPitch;
	private float toYaw;
	private float toPitch;
	private float goalYaw;
	private float goalPitch;
	private double turn;
	private double picked;
	private double speed;
	private double bend;
	private float lastYaw;
	private float lastPitch;
	private int held;

	public Aim(Config config, Random random) {
		this.config = config;
		this.random = random;
	}

	/** First thing in a tick: finishes the turn of the last tick. */
	public void begin(LocalPlayer player) {
		if (active) {
			set(player, toYaw, toPitch);
			active = false;
		} else {
			speed = 0;
		}
		// The rotation that was really sent last. A rider sends it another way, in every tick.
		boolean riding = player.isPassenger();
		held = player.getYRot() == (riding ? lastYaw : player.yRotLast) && player.getXRot() == (riding ? lastPitch : player.xRotLast) ? held + 1 : 0;
		lastYaw = player.getYRot();
		lastPitch = player.getXRot();
	}

	private static void set(LocalPlayer player, float yaw, float pitch) {
		player.setYRot(offAxis(yaw));
		player.setXRot(Mth.clamp(pitch, -MAX_PITCH, MAX_PITCH));
	}

	/** Moves a yaw that is almost exactly 0, 90, 180 or 270 degrees a little to the side. */
	static float offAxis(float yaw) {
		float axis = Math.round(yaw / 90) * 90F;
		return Math.abs(yaw - axis) >= OFF_AXIS ? yaw : axis + (yaw < axis ? -OFF_AXIS : OFF_AXIS);
	}

	/** How many ticks the server has known the current rotation. */
	public int held() {
		return held;
	}

	/** Degrees left to the last goal. */
	public double left(LocalPlayer player) {
		return Math.hypot(Mth.wrapDegrees(goalYaw - player.getYRot()), goalPitch - player.getXRot());
	}

	/** A flick arrives in 2 or 3 ticks. For blocks with a direction. */
	public void look(LocalPlayer player, float yaw, float pitch, boolean flick) {
		yaw = offAxis(yaw);
		pitch = Mth.clamp(pitch, -MAX_PITCH, MAX_PITCH);
		if (Math.abs(Mth.wrapDegrees(yaw - goalYaw)) > 1 || Math.abs(pitch - goalPitch) > 1 || turn == 0) {
			goalYaw = yaw;
			goalPitch = pitch;
			turn = left(player);
			picked = config.aimSpeed.sample(random);
			bend = Math.toRadians((random.nextDouble() * 2 - 1) * MAX_BEND);
		}
		goalYaw = yaw;
		goalPitch = pitch;
		active = true;
		fromYaw = player.getYRot();
		fromPitch = player.getXRot();
		double left = left(player);
		if (left <= SAME) {
			toYaw = fromYaw;
			toPitch = fromPitch;
			speed = 0;
			return;
		}
		speed = flick ? Math.min(FLICK * config.facingSpeed.lo(), left <= LAST_STEP ? left : left * FLICK_BRAKE)
			: step(left, turn, speed, config.aimSpeed.lo(), config.aimSpeed.hi(), picked, config.varyAim.get());
		// The way bends a little at first and is straight at the end, so it always arrives.
		double angle = speed == left ? 0 : bend * Math.min(1, left / turn);
		double part = speed / left;
		double dYaw = Mth.wrapDegrees(goalYaw - fromYaw) * part;
		double dPitch = (goalPitch - fromPitch) * part;
		toYaw = offAxis(fromYaw + (float) (dYaw * Math.cos(angle) - dPitch * Math.sin(angle)));
		toPitch = Mth.clamp(fromPitch + (float) (dYaw * Math.sin(angle) + dPitch * Math.cos(angle)), -MAX_PITCH, MAX_PITCH);
	}

	/** Turns to a click. True once the player looks there and crouches as planned, and the server has known it for this many ticks. */
	boolean at(LocalPlayer player, Click click, boolean flick, int holdTicks) {
		Vec3 look = click.look(player);
		look(player, Clicks.yaw(look), Clicks.pitch(look), flick);
		return player.getLastSentInput().shift() == click.sneak() && Math.abs(player.getEyeY() + look.y - click.point().y) < 0.01 && left(player) < 3
			&& held >= holdTicks;
	}

	/** Degrees to turn in this tick. before is the step of the last tick, or 0 for a camera at rest. */
	static double step(double left, double turn, double before, double slow, double fast, double picked, boolean vary) {
		if (left <= LAST_STEP) {
			return left;
		}
		double speed = vary ? slow + (fast - slow) * Math.sin(Math.PI * Math.clamp(1 - left / turn, 0, 1)) : picked;
		return Math.min(Math.min(speed, before + Math.max(LAST_STEP, speed * SPEED_UP)), left * BRAKE);
	}

	/** Between two ticks, for a smooth picture. */
	public void frame(LocalPlayer player, float partial) {
		if (active && config.smoothCamera.get()) {
			set(player, Mth.lerp(partial, fromYaw, toYaw), Mth.lerp(partial, fromPitch, toPitch));
		}
	}

	public void stop() {
		active = false;
		turn = 0;
		speed = 0;
	}
}
