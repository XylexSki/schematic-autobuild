package dev.autobuild.test;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** What real servers do to a player, and a test server on the same machine does not. */
final class HardServer {
	enum Trouble {
		NONE,
		/** 80 to 230 ms from the player to the server, never the same. */
		LAG,
		/** About 6 ticks per second instead of 20. */
		SLOW,
		/** A plugin puts the player back in place when it sees the view jump. The game then answers with a position and a view. */
		SETBACK,
		/** A plugin looks at a click first and lets it happen some ticks later. */
		LATE,
		VERY_LATE,
		/** A plugin forbids to turn more than 60 degrees at once, and puts the old view back. */
		TURN_BACK,
		/** The server uses the view from some ticks before the click. */
		OLD_VIEW,
		/** The player may not build here. */
		REFUSED,
		/** The server refuses a click on a block that the player does not look at, as anti-cheats do. */
		STRICT
	}

	private static final int LATE_TICKS = 3;
	private static final int VERY_LATE_TICKS = 30;
	private static final int OLD_TICKS = 9;

	static volatile Trouble trouble = Trouble.NONE;
	private static final List<Runnable> LATER = new ArrayList<>();
	private static final List<Integer> DUE = new ArrayList<>();
	private static final List<Vec2> VIEWS = new ArrayList<>();
	private static boolean replay;
	private static Vec2 seen = Vec2.ZERO;

	private HardServer() {
	}

	static void register() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (replay || !(player instanceof ServerPlayer onServer)) {
				return InteractionResult.PASS;
			}
			if (trouble == Trouble.REFUSED || trouble == Trouble.STRICT && !isLookedAt(onServer, hit.getBlockPos())) {
				return InteractionResult.FAIL;
			}
			if (trouble == Trouble.OLD_VIEW) {
				turn(onServer, VIEWS.getFirst());
			}
			if (trouble != Trouble.LATE && trouble != Trouble.VERY_LATE) {
				return InteractionResult.PASS;
			}
			DUE.add(onServer.level().getServer().getTickCount() + (trouble == Trouble.LATE ? LATE_TICKS : VERY_LATE_TICKS));
			LATER.add(() -> onServer.gameMode.useItemOn(onServer, onServer.level(), onServer.getItemInHand(hand), hand, hit));
			return InteractionResult.FAIL;
		});
		ServerTickEvents.END_SERVER_TICK.register(HardServer::tick);
	}

	private static void tick(MinecraftServer server) {
		while (!DUE.isEmpty() && DUE.getFirst() <= server.getTickCount()) {
			DUE.removeFirst();
			replay = true;
			LATER.removeFirst().run();
			replay = false;
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Vec2 now = player.getRotationVector();
			float turned = Math.abs(now.x - seen.x) + Math.abs(Mth.wrapDegrees(now.y - seen.y));
			if (trouble == Trouble.SETBACK && turned > 1) {
				player.connection.teleport(new PositionMoveRotation(player.position(), Vec3.ZERO, 0, 0), Relative.ROTATION);
			}
			if (trouble == Trouble.TURN_BACK && turned > 60) {
				player.connection.teleport(new PositionMoveRotation(player.position(), Vec3.ZERO, seen.y, seen.x), Set.of());
				now = seen;
			}
			seen = now;
			VIEWS.add(now);
			if (VIEWS.size() > OLD_TICKS) {
				VIEWS.removeFirst();
			}
		}
		if (trouble == Trouble.SLOW) {
			try {
				Thread.sleep(160);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	private static boolean isLookedAt(ServerPlayer player, BlockPos pos) {
		Vec3 eye = player.getEyePosition();
		return new AABB(pos).clip(eye, eye.add(player.getViewVector(1).scale(player.blockInteractionRange()))).isPresent();
	}

	private static void turn(ServerPlayer player, Vec2 view) {
		player.setYRot(view.y);
		player.setXRot(view.x);
		player.setYHeadRot(view.y);
	}

	/** Holds back all that the player sends, in the right order. */
	static void addLag(ServerPlayer player) {
		try {
			var field = ServerCommonPacketListenerImpl.class.getDeclaredField("connection");
			field.setAccessible(true);
			var channel = Connection.class.getDeclaredField("channel");
			channel.setAccessible(true);
			((Channel) channel.get(field.get(player.connection))).pipeline().addBefore("packet_handler", "lag", new Lag());
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	private static final class Lag extends ChannelInboundHandlerAdapter {
		private final Random random = new Random(3);
		private final Queue<Object> waiting = new ArrayDeque<>();
		private long last;

		@Override
		public void channelRead(ChannelHandlerContext context, Object packet) {
			long now = System.nanoTime();
			long wait = trouble == Trouble.LAG ? TimeUnit.MILLISECONDS.toNanos(80 + random.nextInt(150)) : 0;
			last = Math.max(last, now + wait);
			waiting.add(packet);
			context.executor().schedule(() -> context.fireChannelRead(waiting.remove()), last - now, TimeUnit.NANOSECONDS);
		}
	}
}
