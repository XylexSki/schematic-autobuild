package dev.autobuild.gui;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/** The look of the menu, the questions and the status lines: smooth letters, round corners and one set of colors. */
public final class Ui {
	public static final int CARD = 0xF0171A21;
	public static final int RAISED = 0xFF272C37;
	public static final int LINE = 0xFF3A414F;
	public static final int TEXT = 0xFFE9ECF1;
	public static final int DIM = 0xFFA0A8B7;
	public static final int ACCENT = 0xFF5AB0FF;
	public static final int GREEN = 0xFF5EDB93;
	public static final int YELLOW = 0xFFFFD166;
	public static final int RED = 0xFFFF7070;
	static final int WHITE = 0xFFFFFFFF;
	private static final int ON_ACCENT = 0xFF0C1420;
	private static final int GLOW = 0x18FFFFFF;

	/** As many as there are font files for. */
	private static final int LARGEST = 8;
	private static final Font TEXT_FONT = font("text");
	private static final Font TITLE_FONT = font("title");
	/** The sizes of the discs that exist already. */
	private static final Set<Integer> DISCS = new HashSet<>();

	private Ui() {
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath("autobuild", path);
	}

	private static int scale() {
		return Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
	}

	/** The game's font class with other letters. The file has to match the GUI scale, or the letters get ragged. */
	private static Font font(String name) {
		Font.Provider game = Minecraft.getInstance().font.provider;
		FontDescription[] sizes = IntStream.rangeClosed(1, LARGEST).mapToObj(scale -> new FontDescription.Resource(id(name + "_" + scale))).toArray(FontDescription[]::new);
		return new Font(new Font.Provider() {
			@Override
			public GlyphSource glyphs(FontDescription wanted) {
				return game.glyphs(wanted.equals(FontDescription.DEFAULT) ? sizes[Math.min(scale(), LARGEST) - 1] : wanted);
			}

			@Override
			public EffectGlyph effect() {
				return game.effect();
			}
		});
	}

	public static Font font() {
		return TEXT_FONT;
	}

	public static void text(GuiGraphics g, String text, int x, int y, int color) {
		g.drawString(TEXT_FONT, text, x, y, color, false);
	}

	public static void textRight(GuiGraphics g, String text, int right, int y, int color) {
		text(g, text, right - TEXT_FONT.width(text), y, color);
	}

	static void title(GuiGraphics g, String text, int x, int y, int width) {
		g.drawString(TITLE_FONT, cut(TITLE_FONT, text, width), x, y, TEXT, false);
	}

	/** Text over as many lines as it needs. Returns where the next one starts. */
	static int wrap(GuiGraphics g, String text, int x, int y, int width, int color) {
		for (FormattedCharSequence line : TEXT_FONT.split(Component.literal(text), width)) {
			g.drawString(TEXT_FONT, line, x, y, color, false);
			y += 11;
		}
		return y;
	}

	static int wrapHeight(String text, int width) {
		return TEXT_FONT.split(Component.literal(text), width).size() * 11;
	}

	public static String cut(String text, int width) {
		return cut(TEXT_FONT, text, width);
	}

	private static String cut(Font font, String text, int width) {
		return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("...")) + "...";
	}

	/** A box with round corners. It is drawn in real pixels, so the corners are smooth at every GUI scale. */
	public static void box(GuiGraphics g, double x, double y, double width, double height, double radius, int color) {
		int scale = scale();
		int left = (int) Math.round(x * scale);
		int top = (int) Math.round(y * scale);
		int right = (int) Math.round((x + width) * scale);
		int bottom = (int) Math.round((y + height) * scale);
		int r = Math.min((int) Math.round(radius * scale), Math.min(right - left, bottom - top) / 2);
		g.pose().pushMatrix();
		g.pose().scale(1F / scale);
		if (r > 0) {
			Identifier disc = disc(r);
			for (int corner = 0; corner < 4; corner++) {
				int u = corner % 2 * r;
				int v = corner / 2 * r;
				g.blit(RenderPipelines.GUI_TEXTURED, disc, u == 0 ? left : right - r, v == 0 ? top : bottom - r, u, v, r, r, 2 * r, 2 * r, color);
			}
			g.fill(left + r, top, right - r, top + r, color);
			g.fill(left + r, bottom - r, right - r, bottom, color);
		}
		g.fill(left, top + r, right, bottom - r, color);
		g.pose().popMatrix();
	}

	static void outline(GuiGraphics g, int x, int y, int width, int height, int radius, int color, int inside) {
		box(g, x, y, width, height, radius, color);
		box(g, x + 1, y + 1, width - 2, height - 2, radius - 1, inside);
	}

	public static void dot(GuiGraphics g, double x, double y, double size, int color) {
		box(g, x, y, size, size, size / 2, color);
	}

	/** A bar that is filled from the left. */
	public static void bar(GuiGraphics g, int x, int y, int width, int height, double part, int color) {
		box(g, x, y, width, height, height / 2.0, LINE);
		if (part > 0) {
			box(g, x, y, Math.max(height, width * Math.min(1, part)), height, height / 2.0, color);
		}
	}

	/** A white disc with a smooth edge, made on first use. */
	private static Identifier disc(int radius) {
		Identifier id = id("disc_" + radius);
		if (DISCS.add(radius)) {
			NativeImage image = new NativeImage(2 * radius, 2 * radius, false);
			for (int x = 0; x < 2 * radius; x++) {
				for (int y = 0; y < 2 * radius; y++) {
					double inside = radius - Math.hypot(x + 0.5 - radius, y + 0.5 - radius) + 0.5;
					image.setPixel(x, y, ARGB.white((float) Mth.clamp(inside, 0, 1)));
				}
			}
			Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(id::toString, image));
		}
		return id;
	}

	/** Only for the keyboard. With the mouse, a frame around what was clicked last just distracts. */
	static boolean showsFocus(boolean focused) {
		return focused && Minecraft.getInstance().getLastInputType().isKeyboard();
	}

	static final class Push extends Button {
		private final boolean main;

		/** The main one stands out. */
		Push(String text, int x, int y, int width, int height, boolean main, Runnable action) {
			super(x, y, width, height, Component.literal(text), button -> action.run(), DEFAULT_NARRATION);
			this.main = main;
		}

		@Override
		protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float delta) {
			int back = active && main ? ACCENT : RAISED;
			if (showsFocus(isFocused())) {
				outline(g, getX(), getY(), width, height, 5, WHITE, back);
			} else {
				box(g, getX(), getY(), width, height, 5, back);
			}
			if (active && isHovered()) {
				box(g, getX(), getY(), width, height, 5, main ? 0x40FFFFFF : GLOW);
			}
			String text = cut(getMessage().getString(), width - 6);
			text(g, text, getX() + (width - TEXT_FONT.width(text)) / 2, getY() + (height - 8) / 2, !active ? 0xFF6B7382 : main ? ON_ACCENT : TEXT);
		}
	}

	static class Field extends EditBox {
		Field(int width, int height, String name) {
			super(TEXT_FONT, 0, 0, width, height, Component.literal(name));
			setTextShadow(false);
		}

		/** Hides the game's frame. */
		@Override
		public boolean isBordered() {
			return false;
		}

		@Override
		public int getInnerWidth() {
			return width - 8;
		}

		@Override
		public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
			outline(g, getX(), getY(), width, height, 4, isFocused() ? ACCENT : isHovered() ? DIM : LINE, 0xFF11141A);
			super.renderWidget(g, mouseX, mouseY, delta);
		}
	}
}
