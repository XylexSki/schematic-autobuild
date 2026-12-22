package dev.autobuild;

import java.util.Locale;
import java.util.Random;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Closes menus one after another, until the server opens none any more. */
final class Menus {
	/** The server needs a moment to open the page behind the closed one. */
	private static final int QUIET_TICKS = 15;

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Random random;
	private boolean closing;
	private int wait;
	private int quiet;

	Menus(Config config, Random random) {
		this.config = config;
		this.random = random;
	}

	static String title(Screen screen) {
		return ChatFormatting.stripFormatting(screen.getTitle().getString()).strip().toLowerCase(Locale.ROOT);
	}

	void closeAll() {
		if (!closing && mc.screen != null) {
			closing = true;
			pause();
		}
	}

	private void pause() {
		wait = Builder.ticks(config.inventorySpeed.sample(random));
		quiet = QUIET_TICKS;
	}

	/** Returns true until every menu stays closed. */
	boolean tick() {
		if (!closing) {
			return false;
		}
		Screen screen = mc.screen;
		if (screen == null) {
			closing = --quiet > 0;
		} else if (--wait <= 0) {
			String title = title(screen);
			AutoBuild.debug("Closing the menu \"{}\"", title);
			screen.onClose();
			pause();
			if (Market.comesBack(title)) {
				quiet = Math.max(quiet, config.orderWait.asInt() * 20);
			}
		}
		return closing;
	}

	void stop() {
		closing = false;
	}
}
