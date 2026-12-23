package dev.autobuild;

import dev.autobuild.gui.BuilderScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** The status lines in the top left corner. Beside the hotbar there is no room for a whole line. */
final class Hud {
	private static final int ROW = 10;

	private Hud() {
	}

	static void render(GuiGraphics g, Builder builder) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options.hideGui || !builder.isVisible() || mc.screen instanceof BuilderScreen || mc.getDebugOverlay().showDebugScreen()) {
			return;
		}
		Font font = mc.font;
		List<FormattedCharSequence> lines = new ArrayList<>();
		lines.add(Component.literal("AutoBuild   ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(String.format(Locale.ROOT, "%.1f blocks/s", builder.blocksPerSecond())).withStyle(ChatFormatting.AQUA)).getVisualOrderText());
		// One line, unless it is longer than the whole screen.
		lines.addAll(font.split(Component.literal("Status: ")
			.append(Component.literal(builder.status()).withStyle(builder.isProblem() ? ChatFormatting.RED : ChatFormatting.GREEN)), g.guiWidth() - 1));
		int seconds = builder.activeSeconds();
		lines.add(Component.literal("Session  ").append(Component.literal(builder.blocks() + " blocks").withStyle(ChatFormatting.GREEN))
			.append(String.format("   %02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)).getVisualOrderText());
		if (builder.plan() != null) {
			lines.add(Component.literal("Left: " + builder.plan().left()).getVisualOrderText());
		}
		int y = 0;
		for (FormattedCharSequence line : lines) {
			g.fill(0, y, font.width(line) + 1, y + ROW, 0x80000000);
			g.drawString(font, line, 0, y + 1, 0xFFFFFFFF);
			y += ROW;
		}
	}
}
