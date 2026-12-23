package dev.autobuild;

import dev.autobuild.gui.BuilderScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

/** The status lines in the bottom left corner. Each stays on one line. */
final class Hud {
	static final String STATUS = "Status: ";
	private static final int ROW = 10;
	/** The game keeps this much room below its chat. */
	private static final int BELOW_CHAT = 40;

	private Hud() {
	}

	/** Whether a whole line has room between the left and the right side of the screen. */
	static boolean fits(String line) {
		Minecraft mc = Minecraft.getInstance();
		return mc.font.width(line) < mc.getWindow().getGuiScaledWidth();
	}

	private static String cut(String text, int width) {
		Font font = Minecraft.getInstance().font;
		return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("...")) + "...";
	}

	/** Nothing while it is hidden. */
	private static List<Component> lines(Builder builder) {
		Minecraft mc = Minecraft.getInstance();
		List<Component> lines = new ArrayList<>();
		if (mc.options.hideGui || !builder.isVisible() || mc.screen instanceof BuilderScreen || mc.screen instanceof ChatScreen || mc.getDebugOverlay().showDebugScreen()) {
			return lines;
		}
		int width = mc.getWindow().getGuiScaledWidth() - 1;
		// At the top, where a long text does not cover the hearts or the hotbar.
		if (!builder.news().isEmpty()) {
			lines.add(Component.literal(cut(builder.news(), width)).withStyle(builder.isBadNews() ? ChatFormatting.RED : ChatFormatting.YELLOW));
		}
		lines.add(Component.literal("AutoBuild   ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(String.format(Locale.ROOT, "%.1f blocks/s", builder.blocksPerSecond())).withStyle(ChatFormatting.AQUA)));
		lines.add(Component.literal(STATUS).append(Component.literal(cut(builder.status(), width - mc.font.width(STATUS)))
			.withStyle(builder.isProblem() ? ChatFormatting.RED : ChatFormatting.GREEN)));
		int seconds = builder.activeSeconds();
		lines.add(Component.literal("Session  ").append(Component.literal(builder.blocks() + " blocks").withStyle(ChatFormatting.GREEN))
			.append(String.format("   %02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)));
		if (builder.plan() != null) {
			lines.add(Component.literal("Left: " + builder.plan().left()));
		}
		return lines;
	}

	static void render(GuiGraphics g, Builder builder) {
		Font font = Minecraft.getInstance().font;
		List<Component> lines = lines(builder);
		int y = g.guiHeight() - lines.size() * ROW;
		for (Component line : lines) {
			g.fill(0, y, font.width(line) + 1, y + ROW, 0x80000000);
			g.drawString(font, line, 0, y + 1, 0xFFFFFFFF);
			y += ROW;
		}
	}

	/** Moves the chat up while the lines need its room. */
	static void renderChat(GuiGraphics g, Builder builder, Runnable chat) {
		g.pose().pushMatrix();
		g.pose().translate(0, Math.min(0, BELOW_CHAT - lines(builder).size() * ROW));
		chat.run();
		g.pose().popMatrix();
	}
}
