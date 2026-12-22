package dev.autobuild;

import java.util.Random;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/** Turns the player's camera a bit every tick. The rotation is real: the server gets the same one the player sees. */
public final class Aim {
	private static final float SAME = 0.05F;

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
	private float sentYaw;
	private float sentPitch;
	private int held;

	public Aim(Config config, Random random) {
		this.config = config;
		this.random = random;
	}

	/** First thing in a tick: finishes the turn of the last tick. */
	public void begin(LocalPlayer player) {
		if (active) {
			player.setYRot(toYaw);
			player.setXRot(toPitch);
			active = false;
		}
		held = player.getYRot() == sentYaw && player.getXRot() == sentPitch ? held + 1 : 0;
		sentYaw = player.getYRot();
		sentPitch = player.getXRot();
	}

	/** How many ticks the server has known the current rotation. */
	public int held() {
		return held;
	}

	/** Degrees left to the last goal. */
	public double left(LocalPlayer player) {
		return Math.hypot(Mth.wrapDegrees(goalYaw - player.getYRot()), goalPitch - player.getXRot());
	}

	public void look(LocalPlayer player, float yaw, float pitch, double speedUp) {
		if (Math.abs(Mth.wrapDegrees(yaw - goalYaw)) > 1 || Math.abs(pitch - goalPitch) > 1 || turn == 0) {
			goalYaw = yaw;
			goalPitch = pitch;
			turn = left(player);
			picked = config.aimSpeed.sample(random);
		}
		goalYaw = yaw;
		goalPitch = pitch;
		active = true;
		fromYaw = player.getYRot();
		fromPitch = player.getXRot();
		double left = left(player);
		double part = left <= SAME ? 0 : step(left, turn, config.aimSpeed.lo(), config.aimSpeed.hi(), picked, config.varyAim.get(), speedUp) / left;
		toYaw = fromYaw + (float) (Mth.wrapDegrees(goalYaw - fromYaw) * part);
		toPitch = Mth.clamp(fromPitch + (float) ((goalPitch - fromPitch) * part), -90, 90);
	}

	static double step(double left, double turn, double slow, double fast, double picked, boolean vary, double speedUp) {
		double speed = vary ? slow + (fast - slow) * Math.sin(Math.PI * Math.clamp(1 - left / turn, 0, 1)) : picked;
		return Math.min(left, speed * speedUp);
	}

	/** Between two ticks, for a smooth picture. */
	public void frame(LocalPlayer player, float partial) {
		if (active && config.smoothCamera.get()) {
			player.setYRot(Mth.lerp(partial, fromYaw, toYaw));
			player.setXRot(Mth.lerp(partial, fromPitch, toPitch));
		}
	}

	public void stop() {
		active = false;
		turn = 0;
	}
}
