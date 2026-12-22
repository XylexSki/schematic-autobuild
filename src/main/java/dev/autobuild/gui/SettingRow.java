package dev.autobuild.gui;

import dev.autobuild.Setting;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** One option in the menu. The mouse and the keyboard (left, right, enter) both work. */
final class SettingRow extends ContainerObjectSelectionList.Entry<SettingRow> {
	private static final int WHITE = 0xFFF4F4F4;
	private static final int TEXT = 0xFFD8D8D8;
	private static final int GREY = 0xFF9A9A9A;
	private static final int TRACK = 0xFF343734;
	private static final int KNOB = 3;

	private final Control control;

	SettingRow(Setting setting) {
		control = new Control(setting);
	}

	static int height(Setting setting) {
		return setting instanceof Setting.Num ? 29 : 22;
	}

	@Override
	public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
		control.setRectangle(getContentWidth(), getContentHeight(), getContentX(), getContentY());
		control.render(g, mouseX, mouseY, delta);
	}

	@Override
	public List<? extends GuiEventListener> children() {
		return List.of(control);
	}

	@Override
	public List<? extends NarratableEntry> narratables() {
		return List.of(control);
	}

	private static final class Control extends AbstractWidget {
		private final Setting setting;
		private boolean draggingLow;

		Control(Setting setting) {
			super(0, 0, 0, 0, Component.literal(setting.label));
			this.setting = setting;
			setTooltip(Tooltip.create(Component.literal(setting.label + "\n").append(Component.literal(setting.help).withStyle(ChatFormatting.GRAY))));
		}

		@Override
		protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
			Font font = Minecraft.getInstance().font;
			int textY = setting instanceof Setting.Num ? getY() + 4 : getY() + (height - 8) / 2;
			if (isFocused()) {
				g.renderOutline(getX() - 1, getY(), width + 2, height, GREY);
			}
			g.drawString(font, setting.label, getX() + 4, textY, isHoveredOrFocused() ? WHITE : TEXT, false);
			int right = getRight() - 4;
			switch (setting) {
				case Setting.Bool bool -> {
					int y = getY() + (height - 9) / 2;
					g.fill(right - 17, y, right, y + 9, bool.get() ? WHITE : TRACK);
					int knob = bool.get() ? right - 8 : right - 16;
					g.fill(knob, y + 1, knob + 7, y + 8, bool.get() ? 0xFF1C1E1C : 0xFF757775);
				}
				case Setting.Choice<?> choice -> g.drawString(font, choice.text(), right - font.width(choice.text()), textY, GREY, false);
				case Setting.Num num -> {
					g.drawString(font, num.text(), right - font.width(num.text()), textY, GREY, false);
					int y = getY() + 19;
					int low = x(num, num.range ? num.lo() : num.min);
					int high = x(num, num.hi());
					g.fill(left(), y, left() + track(), y + 1, TRACK);
					g.fill(low, y, high, y + 1, WHITE);
					if (num.range) {
						arrow(g, low, y, -1);
						arrow(g, high, y, 1);
					} else {
						g.fill(high - 2, y - KNOB, high + 3, y + KNOB + 1, WHITE);
						g.fill(high - 3, y - 2, high + 4, y + 3, WHITE);
					}
				}
			}
		}

		/** An arrow head that points to the middle of the range. */
		private static void arrow(GuiGraphics g, int x, int y, int side) {
			for (int i = 0; i <= KNOB; i++) {
				g.fill(x + side * i, y - i, x + side * i + 1, y + i + 1, WHITE);
			}
		}

		private int left() {
			return getX() + 4 + KNOB;
		}

		private int track() {
			return width - 8 - 2 * KNOB;
		}

		private int x(Setting.Num num, double value) {
			return left() + (int) Math.round((value - num.min) / (num.max - num.min) * track());
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubled) {
			switch (setting) {
				case Setting.Bool bool -> bool.set(!bool.get());
				case Setting.Choice<?> choice -> choice.cycle(1);
				case Setting.Num num -> {
					double value = valueAt(num, event.x());
					draggingLow = num.range && (value < num.lo() || value - num.lo() < num.hi() - value);
					drag(num, value);
				}
			}
		}

		@Override
		protected void onDrag(MouseButtonEvent event, double dx, double dy) {
			if (setting instanceof Setting.Num num) {
				drag(num, valueAt(num, event.x()));
			}
		}

		private double valueAt(Setting.Num num, double mouseX) {
			return num.min + Mth.clamp((mouseX - left()) / track(), 0, 1) * (num.max - num.min);
		}

		private void drag(Setting.Num num, double value) {
			if (!num.range) {
				num.set(value, value);
			} else if (draggingLow) {
				num.set(Math.min(value, num.hi()), num.hi());
			} else {
				num.set(num.lo(), Math.max(value, num.lo()));
			}
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			int step = event.isRight() ? 1 : event.isLeft() ? -1 : 0;
			if (step == 0 && !(event.isSelection() && !(setting instanceof Setting.Num))) {
				return false;
			}
			switch (setting) {
				case Setting.Bool bool -> bool.set(step == 0 ? !bool.get() : step > 0);
				case Setting.Choice<?> choice -> choice.cycle(step == 0 ? 1 : step);
				case Setting.Num num -> {
					double change = step * num.step;
					if (!num.range) {
						num.set(num.lo() + change, 0);
					} else if (event.hasShiftDown()) {
						num.set(Math.min(num.lo() + change, num.hi()), num.hi());
					} else {
						num.set(num.lo(), Math.max(num.hi() + change, num.lo()));
					}
				}
			}
			return true;
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			output.add(NarratedElementType.TITLE, Component.literal(setting.label + ": " + setting.text()));
			String usage = "Left and right change it";
			output.add(NarratedElementType.USAGE, Component.literal(setting instanceof Setting.Num num && num.range
				? usage + ". Hold shift to change the lower end" : usage));
		}
	}
}
