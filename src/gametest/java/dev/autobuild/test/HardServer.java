package dev.autobuild.test;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** What real servers do to a player, and a test server on the same machine does not. */
final class HardServer {
	enum Trouble {
		NONE,
		/** 80 to 230 ms from the player to the server, never the same. */
		LAG,
		/** About 6 ticks per second instead of 20. */
		SLOW,
		/** The server refuses a click on a block that the player does not look at, as anti-cheats do. */
		STRICT
	}

	static volatile Trouble trouble = Trouble.NONE;
	/** All that the player sent. */
	static final Queue<Object> PACKETS = new ConcurrentLinkedQueue<>();

	private HardServer() {
	}

	static void register() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) ->
			trouble == Trouble.STRICT && player instanceof ServerPlayer onServer && !isLookedAt(onServer, hit.getBlockPos()) ? InteractionResult.FAIL : InteractionResult.PASS);
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (trouble == Trouble.SLOW) {
				try {
					Thread.sleep(160);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		});
	}

	private static boolean isLookedAt(ServerPlayer player, BlockPos pos) {
		Vec3 eye = player.getEyePosition();
		return new AABB(pos).clip(eye, eye.add(player.getViewVector(1).scale(player.blockInteractionRange()))).isPresent();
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
			PACKETS.add(packet);
			long now = System.nanoTime();
			long wait = trouble == Trouble.LAG ? TimeUnit.MILLISECONDS.toNanos(80 + random.nextInt(150)) : 0;
			last = Math.max(last, now + wait);
			waiting.add(packet);
			context.executor().schedule(() -> context.fireChannelRead(waiting.remove()), last - now, TimeUnit.NANOSECONDS);
		}
	}
}
