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

/** The status lines in the bottom left corner. */
final class Hud {
	/** Four rows of this height end exactly where the chat begins. A long status takes the place of the other lines. */
	private static final int ROWS = 4;
	private static final int ROW = 10;
	private static final int HALF_HOTBAR = 91;

	private Hud() {
	}

	static void render(GuiGraphics g, Builder builder) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options.hideGui || !builder.isVisible() || mc.screen instanceof BuilderScreen) {
			return;
		}
		Font font = mc.font;
		int width = Math.max(100, g.guiWidth() / 2 - HALF_HOTBAR - 34);
		List<FormattedCharSequence> lines = new ArrayList<>();
		lines.add(Component.literal("AutoBuild   ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(String.format(Locale.ROOT, "%.1f blocks/s", builder.blocksPerSecond())).withStyle(ChatFormatting.AQUA)).getVisualOrderText());
		List<FormattedCharSequence> status = font.split(Component.literal("Status: ")
			.append(Component.literal(builder.status()).withStyle(builder.isProblem() ? ChatFormatting.RED : ChatFormatting.GREEN)), width);
		if (status.size() < ROWS) {
			lines.addAll(status);
		} else {
			lines.addAll(status.subList(0, ROWS - 2));
			lines.add(Component.literal("... full text: press " + AutoBuild.menuKey()).getVisualOrderText());
		}
		int seconds = builder.activeSeconds();
		if (lines.size() < ROWS) {
			lines.add(Component.literal("Session  ").append(Component.literal(builder.blocks() + " blocks").withStyle(ChatFormatting.GREEN))
				.append(String.format("   %02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)).getVisualOrderText());
		}
		if (builder.plan() != null && lines.size() < ROWS) {
			lines.add(Component.literal("Left: " + builder.plan().left()).getVisualOrderText());
		}
		int y = g.guiHeight() - lines.size() * ROW;
		for (FormattedCharSequence line : lines) {
			g.fill(0, y, font.width(line) + 1, y + ROW, 0x80000000);
			g.drawString(font, line, 0, y + 1, 0xFFFFFFFF);
			y += ROW;
		}
	}
}
