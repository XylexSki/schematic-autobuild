package dev.autobuild;

import dev.autobuild.gui.BuilderScreen;
import dev.autobuild.gui.Ui;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.player.AbstractClientPlayer;

/** The status in the bottom left corner: what it does on one line each, and a card with the numbers and the team below it. */
final class Hud {
	private static final int BACK = 0xD0171A21;
	private static final int EDGE = 4;
	private static final int PAD = 6;
	private static final int ROW = 11;
	/** Room for the dot in front of a line. */
	private static final int DOT = 10;
	private static final int WIDE = 136;
	/** The hearts and the armor of the player end this far above the bottom. */
	private static final int HEARTS = 52;
	/** The game keeps this much room below its chat. */
	private static final int BELOW_CHAT = 40;
	private static final int MOST_NAMES = 8;

	private Hud() {
	}

	/** Whether a whole message has room between the left and the right side of the screen. */
	static boolean fits(String line) {
		return Ui.font().width(line) <= room();
	}

	private static int room() {
		return Minecraft.getInstance().getWindow().getGuiScaledWidth() - 2 * (EDGE + PAD) - DOT;
	}

	private static boolean isHidden(Builder builder) {
		Minecraft mc = Minecraft.getInstance();
		return mc.options.hideGui || !builder.isVisible() || mc.screen instanceof BuilderScreen || mc.screen instanceof ChatScreen || mc.getDebugOverlay().showDebugScreen();
	}

	private static int numbersHeight(Builder builder) {
		Team team = builder.team();
		int names = team == null ? 0 : Math.min(MOST_NAMES + 1, team.players().size());
		return 2 * PAD - 2 + 2 * ROW + (builder.plan() == null ? 0 : ROW + 7) + (names == 0 ? 0 : 5 + names * ROW);
	}

	/** How far above the bottom the lines start. A long one must not cover the hearts. */
	private static int linesBottom(Builder builder) {
		return Math.max(EDGE + numbersHeight(builder) + 3, HEARTS);
	}

	private static int linesHeight(Builder builder) {
		return 2 * PAD - 2 + (builder.news().isEmpty() ? 1 : 2) * ROW;
	}

	static void render(GuiGraphics g, Builder builder) {
		if (isHidden(builder)) {
			return;
		}
		String status = Ui.cut(builder.status(), room());
		String news = Ui.cut(builder.news(), room());
		int y = g.guiHeight() - linesBottom(builder) - linesHeight(builder);
		Ui.box(g, EDGE, y, 2 * PAD + DOT + Math.max(Ui.font().width(status), Ui.font().width(news)), linesHeight(builder), 5, BACK);
		y += PAD;
		if (!news.isEmpty()) {
			line(g, news, y, builder.isBadNews() ? Ui.RED : Ui.YELLOW, builder.isBadNews() ? Ui.RED : Ui.YELLOW);
			y += ROW;
		}
		boolean runs = builder.state() == Builder.State.RUNNING;
		line(g, status, y, builder.isProblem() ? Ui.RED : runs ? Ui.GREEN : Ui.DIM, builder.isProblem() ? Ui.RED : Ui.TEXT);
		renderNumbers(g, builder, g.guiHeight() - EDGE - numbersHeight(builder));
	}

	private static void line(GuiGraphics g, String text, int y, int dot, int color) {
		Ui.dot(g, EDGE + PAD, y + 1, 6, dot);
		Ui.text(g, text, EDGE + PAD + DOT, y, color);
	}

	private static void renderNumbers(GuiGraphics g, Builder builder, int y) {
		int left = EDGE + PAD;
		int right = EDGE + WIDE - PAD;
		Ui.box(g, EDGE, y, WIDE, numbersHeight(builder), 5, BACK);
		y += PAD;
		Ui.text(g, "AutoBuild", left, y, Ui.ACCENT);
		Ui.textRight(g, String.format(Locale.ROOT, "%.1f blocks/s", builder.blocksPerSecond()), right, y, Ui.TEXT);
		y += ROW;
		int seconds = builder.activeSeconds();
		Ui.text(g, "Session: " + builder.blocks(), left, y, Ui.DIM);
		Ui.textRight(g, String.format("%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60), right, y, Ui.DIM);
		y += ROW;
		Plan plan = builder.plan();
		if (plan != null) {
			int total = Math.max(1, plan.cells.size());
			Ui.text(g, "Left: " + plan.left(), left, y, Ui.DIM);
			Ui.textRight(g, plan.done() * 100L / total + "%", right, y, Ui.DIM);
			Ui.bar(g, left, y + ROW + 1, right - left, 3, (double) plan.done() / total, Ui.ACCENT);
			y += ROW + 7;
		}
		Team team = builder.team();
		if (team == null) {
			return;
		}
		g.fill(left, y + 1, right, y + 2, Ui.LINE);
		y += 5;
		int more = team.players().size() - MOST_NAMES;
		for (AbstractClientPlayer mate : team.players().subList(0, Math.min(MOST_NAMES, team.players().size()))) {
			boolean me = mate == Minecraft.getInstance().player;
			Ui.dot(g, left, y + 1, 6, team.color(mate));
			Ui.text(g, Ui.cut(me ? "You" : mate.getGameProfile().name(), right - left - DOT), left + DOT, y, me ? Ui.TEXT : Ui.DIM);
			y += ROW;
		}
		if (more > 0) {
			Ui.text(g, "and " + more + " more", left + DOT, y, Ui.DIM);
		}
	}

	/** Moves the chat up while the lines need its room. */
	static void renderChat(GuiGraphics g, Builder builder, Runnable chat) {
		g.pose().pushMatrix();
		g.pose().translate(0, isHidden(builder) ? 0 : Math.min(0, BELOW_CHAT - linesBottom(builder) - linesHeight(builder) - 2));
		chat.run();
		g.pose().popMatrix();
	}
}
