package dev.autobuild.gui;

import dev.autobuild.Setting;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** One option in the menu. The mouse and the keyboard (left, right, enter) both work. */
abstract class SettingRow extends ContainerObjectSelectionList.Entry<SettingRow> {
	private static final int WHITE = 0xFFF4F4F4;
	private static final int TEXT = 0xFFD8D8D8;
	private static final int GREY = 0xFF9A9A9A;
	private static final int RED = 0xFFFF6B6B;
	private static final int TRACK = 0xFF343734;
	private static final int KNOB = 3;
	/** Any size will do until it is drawn, but without one the box scrolls its text out of sight. */
	private static final int BOX = 100;

	private final List<AbstractWidget> widgets;

	private SettingRow(List<AbstractWidget> widgets) {
		this.widgets = widgets;
	}

	static SettingRow of(Setting setting) {
		return switch (setting) {
			case Setting.Address address -> new AddressRow(address);
			case Setting.Material material -> new MaterialRow(material);
			case Setting.Num num -> new NumRow(num);
			default -> new ControlRow(setting);
		};
	}

	static int height(Setting setting) {
		return switch (setting) {
			case Setting.Num num -> 29;
			case Setting.Address address -> 34;
			case Setting.Material material -> 46 + MaterialRow.SHOWN * MaterialRow.LINE;
			default -> 22;
		};
	}

	@Override
	public List<? extends GuiEventListener> children() {
		return widgets;
	}

	@Override
	public List<? extends NarratableEntry> narratables() {
		return widgets;
	}

	private static Tooltip help(Setting setting) {
		return Tooltip.create(Component.literal(setting.label + "\n").append(Component.literal(setting.help).withStyle(ChatFormatting.GRAY)));
	}

	private static EditBox box(Setting setting, String hint) {
		EditBox box = new EditBox(Minecraft.getInstance().font, 0, 0, BOX, 15, Component.literal(setting.label));
		box.setMaxLength(400);
		box.setHint(Component.literal(hint).withStyle(ChatFormatting.GRAY));
		box.setTooltip(help(setting));
		return box;
	}

	void label(GuiGraphics g, String text, int y, int color) {
		g.drawString(Minecraft.getInstance().font, text, getContentX() + 4, getContentY() + y, color, false);
	}

	private static final class ControlRow extends SettingRow {
		private final Control control;

		ControlRow(Setting setting) {
			this(new Control(setting));
		}

		private ControlRow(Control control) {
			super(List.of(control));
			this.control = control;
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			control.setRectangle(getContentWidth(), getContentHeight(), getContentX(), getContentY());
			control.render(g, mouseX, mouseY, delta);
		}
	}

	/** A slider, and a box for each value to type it exactly. */
	private static final class NumRow extends SettingRow {
		private final Setting.Num num;
		private final Control slider;
		/** The low end and the high end, or only one value. */
		private final List<EditBox> boxes;

		NumRow(Setting.Num num) {
			this(num, new Control(num), num.range ? List.of(box(num, true), box(num, false)) : List.of(box(num, true)));
		}

		private NumRow(Setting.Num num, Control slider, List<EditBox> boxes) {
			// The slider covers the whole row, so the boxes get the clicks first.
			super(Stream.concat(boxes.stream(), Stream.of(slider)).toList());
			this.num = num;
			this.slider = slider;
			this.boxes = boxes;
		}

		private static EditBox box(Setting.Num num, boolean low) {
			String name = num.label + (num.range ? low ? " low" : " high" : " value");
			double[] before = new double[2];
			EditBox box = new EditBox(Minecraft.getInstance().font, 0, 0, BOX, 12, Component.literal(name)) {
				@Override
				public void setFocused(boolean focused) {
					super.setFocused(focused);
					if (focused) {
						before[0] = num.lo();
						before[1] = num.hi();
						// So typing replaces the old value.
						moveCursorToEnd(false);
						setHighlightPos(0);
					}
				}
			};
			box.setMaxLength(10);
			box.setTooltip(Tooltip.create(Component.literal("Type a number from " + Setting.Num.show(num.min) + " to " + Setting.Num.show(num.max))));
			box.setResponder(text -> {
				if (box.isFocused()) {
					// Otherwise a wrong "5000" would leave the "500" that was typed on the way.
					num.set(before[0], before[1]);
				}
				box.setTextColor(num.type(text, low) ? WHITE : RED);
			});
			return box;
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			slider.setRectangle(getContentWidth(), getContentHeight(), getContentX(), getContentY());
			slider.render(g, mouseX, mouseY, delta);
			Font font = Minecraft.getInstance().font;
			int size = 10 + Math.max(font.width(num.step < 1 ? "0.00" : Setting.Num.show(num.min)), font.width(Setting.Num.show(num.max)));
			for (int i = 0; i < boxes.size(); i++) {
				EditBox box = boxes.get(i);
				String value = Setting.Num.show(i == 0 ? num.lo() : num.hi());
				if (!box.isFocused() && !box.getValue().equals(value)) {
					box.setValue(value);
				}
				box.setRectangle(size, 12, getContentX() + getContentWidth() - 2 - (boxes.size() - i) * (size + 2), getContentY() + 1);
				box.render(g, mouseX, mouseY, delta);
			}
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (event.isConfirmation() && getFocused() instanceof EditBox) {
				setFocused(null);
				return true;
			}
			return super.keyPressed(event);
		}
	}

	private static final class AddressRow extends SettingRow {
		private final Setting.Address address;
		private final EditBox box;

		AddressRow(Setting.Address address) {
			this(address, box(address, address.text()));
		}

		private AddressRow(Setting.Address address, EditBox box) {
			super(List.of(box));
			this.address = address;
			this.box = box;
			box.setValue(address.get());
			// It is a secret, so it only shows while it is edited.
			box.addFormatter((text, start) -> FormattedCharSequence.forward(box.isFocused() ? text : "*".repeat(Math.min(12, text.length())), Style.EMPTY));
			box.setResponder(text -> {
				boolean valid = Setting.Address.isValid(text.strip());
				box.setTextColor(valid ? WHITE : RED);
				if (valid) {
					address.set(text.strip());
				}
			});
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			boolean valid = Setting.Address.isValid(box.getValue().strip());
			label(g, valid ? address.label : address.label + ": use https://", 3, valid ? TEXT : RED);
			box.setRectangle(getContentWidth() - 4, 15, getContentX() + 2, getContentY() + 14);
			box.render(g, mouseX, mouseY, delta);
		}
	}

	/** The chosen block, a search box and the first blocks that match. */
	private static final class MaterialRow extends SettingRow {
		static final int SHOWN = 6;
		static final int LINE = 18;

		private final Setting.Material material;
		private final EditBox search;
		private final List<Pick> picks;

		MaterialRow(Setting.Material material) {
			this(material, box(material, "Find block"), IntStream.range(0, SHOWN).mapToObj(i -> new Pick(material)).toList());
		}

		private MaterialRow(Setting.Material material, EditBox search, List<Pick> picks) {
			super(Stream.concat(Stream.of(search), picks.stream()).toList());
			this.material = material;
			this.search = search;
			this.picks = picks;
			List<Block> blocks = Stream.concat(Stream.of(Blocks.AIR), BuiltInRegistries.BLOCK.stream().filter(block -> block != Blocks.AIR && Setting.Material.isValid(block))
				.sorted(Comparator.comparing(MaterialRow::name))).toList();
			search.setResponder(text -> show(blocks, text));
			show(blocks, "");
		}

		private static String name(Block block) {
			return block == Blocks.AIR ? "None" : block.getName().getString();
		}

		private void show(List<Block> blocks, String text) {
			String wanted = text.strip().toLowerCase(Locale.ROOT);
			List<Block> found = blocks.stream().filter(block -> name(block).toLowerCase(Locale.ROOT).contains(wanted)).limit(SHOWN).toList();
			for (int i = 0; i < SHOWN; i++) {
				picks.get(i).show(i < found.size() ? found.get(i) : null);
			}
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			label(g, material.label, 3, TEXT);
			label(g, material.text(), 14, GREY);
			search.setRectangle(getContentWidth() - 4, 15, getContentX() + 2, getContentY() + 25);
			search.render(g, mouseX, mouseY, delta);
			for (int i = 0; i < SHOWN; i++) {
				picks.get(i).setRectangle(getContentWidth() - 4, LINE - 1, getContentX() + 2, getContentY() + 43 + i * LINE);
				picks.get(i).render(g, mouseX, mouseY, delta);
			}
		}
	}

	private static final class Pick extends AbstractWidget {
		private final Setting.Material material;
		private Block block;

		Pick(Setting.Material material) {
			super(0, 0, 0, 0, Component.empty());
			this.material = material;
		}

		void show(Block block) {
			this.block = block;
			visible = block != null;
			active = visible;
			if (visible) {
				setMessage(Component.literal(MaterialRow.name(block)));
			}
		}

		@Override
		protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
			g.fill(getX(), getY(), getRight(), getBottom(), 0xFF1A1C1A);
			if (block == material.get() || isHoveredOrFocused()) {
				g.renderOutline(getX(), getY(), width, height, isHoveredOrFocused() ? GREY : TRACK);
			}
			g.renderItem(new ItemStack(block), getX() + 3, getY());
			g.drawString(Minecraft.getInstance().font, getMessage(), getX() + 23, getY() + 5, isHoveredOrFocused() ? WHITE : TEXT, false);
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubled) {
			material.set(block);
		}

		@Override
		public boolean keyPressed(KeyEvent event) {
			if (event.isSelection()) {
				material.set(block);
			}
			return event.isSelection();
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			output.add(NarratedElementType.TITLE, Component.literal(material.label + ": ").append(getMessage()));
			output.add(NarratedElementType.USAGE, Component.literal(block == material.get() ? "Selected" : "Press enter to use it"));
		}
	}

	private static final class Control extends AbstractWidget {
		private final Setting setting;
		private boolean draggingLow;

		Control(Setting setting) {
			super(0, 0, 0, 0, Component.literal(setting.label));
			this.setting = setting;
			setTooltip(help(setting));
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
				default -> {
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
				default -> {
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
			return num.min + Math.round(Mth.clamp((mouseX - left()) / track(), 0, 1) * (num.max - num.min) / num.step) * num.step;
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
				default -> {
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
