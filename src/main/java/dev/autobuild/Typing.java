package dev.autobuild;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.StringUtil;

/** Sends commands, each after the time it takes to type it. */
final class Typing {
	private final Config config;
	private final Random random;
	private final Deque<String> commands = new ArrayDeque<>();
	private int wait;

	Typing(Config config, Random random) {
		this.config = config;
		this.random = random;
	}

	/** Without the slash. */
	void type(String command) {
		if (commands.isEmpty()) {
			pause();
		}
		commands.add(clean(command));
	}

	/** Like the chat box does: a server disconnects players who send color codes or control characters. */
	static String clean(String command) {
		return StringUtil.filterText(ChatFormatting.stripFormatting(command));
	}

	private void pause() {
		wait = (int) Math.round(config.commandDelay.sample(random) * 20);
	}

	/** The player's own world has no commands of servers, such as /ah, unless a mod adds them. */
	static boolean knows(LocalPlayer player, String command) {
		return !Minecraft.getInstance().hasSingleplayerServer() || player.connection.getCommands().getRoot().getChild(command) != null;
	}

	/** Returns true while there is something left to type. */
	boolean tick(LocalPlayer player) {
		if (!commands.isEmpty() && --wait <= 0) {
			String command = commands.removeFirst();
			AutoBuild.debug("Sending /{}", command);
			player.connection.sendCommand(command);
			pause();
		}
		return !commands.isEmpty();
	}

	void stop() {
		commands.clear();
	}
}
