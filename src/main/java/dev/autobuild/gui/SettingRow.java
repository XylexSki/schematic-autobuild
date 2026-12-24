package dev.autobuild.gui;

import dev.autobuild.Setting;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.EditBox;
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
	private static final int KNOB = 4;
	/** Any size will do until it is drawn, but without one the box scrolls its text out of sight. */
	private static final int BOX = 100;

	/** Null for a heading. */
	final Setting setting;
	private final List<AbstractWidget> widgets;

	private SettingRow(Setting setting, List<AbstractWidget> widgets) {
		this.setting = setting;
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
			case Setting.Num num -> 33;
			case Setting.Address address -> 36;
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

	private static EditBox box(Setting setting, String hint) {
		EditBox box = new Ui.Field(BOX, 16, setting.label);
		box.setMaxLength(400);
		box.setHint(Component.literal(hint).withStyle(style -> style.withColor(Ui.DIM).withShadowColor(0)));
		return box;
	}

	void label(GuiGraphics g, String text, int y, int color) {
		Ui.text(g, text, getContentX() + 6, getContentY() + y, color);
	}

	/** The name of a group of options. */
	static final class Heading extends SettingRow {
		static final int HEIGHT = 24;
		private final String text;

		Heading(String text) {
			super(null, List.of());
			this.text = text;
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			label(g, text, 9, Ui.ACCENT);
			int left = getContentX() + 12 + Ui.font().width(text);
			g.fill(left, getContentY() + 13, getContentX() + getContentWidth() - 6, getContentY() + 14, Ui.RAISED);
		}
	}

	private static final class ControlRow extends SettingRow {
		private final Control control;

		ControlRow(Setting setting) {
			this(new Control(setting));
		}

		private ControlRow(Control control) {
			super(control.setting, List.of(control));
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
			super(num, Stream.concat(boxes.stream(), Stream.of(slider)).toList());
			this.num = num;
			this.slider = slider;
			this.boxes = boxes;
		}

		private static EditBox box(Setting.Num num, boolean low) {
			String name = num.label + (num.range ? low ? " low" : " high" : " value");
			double[] before = new double[2];
			EditBox box = new Ui.Field(BOX, 14, name) {
				@Override
				public void setFocused(boolean focused) {
					super.setFocused(focused);
					if (focused) {
						before[0] = num.lo();
						before[1] = num.hi();
						// So typing replaces the old value.
						moveCursorToEnd(false);
						setHighlightPos(0);
					} else {
						setHighlightPos(getCursorPosition());
					}
				}
			};
			box.setMaxLength(10);
			box.setResponder(text -> {
				if (box.isFocused()) {
					// Otherwise a wrong "5000" would leave the "500" that was typed on the way.
					num.set(before[0], before[1]);
				}
				box.setTextColor(num.type(text, low) ? Ui.TEXT : Ui.RED);
			});
			return box;
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			slider.setRectangle(getContentWidth(), getContentHeight(), getContentX(), getContentY());
			slider.render(g, mouseX, mouseY, delta);
			Font font = Ui.font();
			int size = 12 + Math.max(font.width(num.step < 1 ? "0.00" : Setting.Num.show(num.min)), font.width(Setting.Num.show(num.max)));
			for (int i = 0; i < boxes.size(); i++) {
				EditBox box = boxes.get(i);
				String value = Setting.Num.show(i == 0 ? num.lo() : num.hi());
				if (!box.isFocused() && !box.getValue().equals(value)) {
					box.setValue(value);
				}
				box.setRectangle(size, 14, getContentX() + getContentWidth() - 3 - (boxes.size() - i) * (size + 3), getContentY() + 2);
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
			super(address, List.of(box));
			this.address = address;
			this.box = box;
			box.setValue(address.get());
			// It is a secret, so it only shows while it is edited.
			box.addFormatter((text, start) -> FormattedCharSequence.forward(box.isFocused() ? text : "*".repeat(Math.min(12, text.length())), Style.EMPTY));
			box.setResponder(text -> {
				boolean valid = Setting.Address.isValid(text.strip());
				box.setTextColor(valid ? Ui.TEXT : Ui.RED);
				if (valid) {
					address.set(text.strip());
				}
			});
		}

		@Override
		public void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
			boolean valid = Setting.Address.isValid(box.getValue().strip());
			label(g, valid ? address.label : address.label + ": use https://", 4, valid ? Ui.TEXT : Ui.RED);
			box.setRectangle(getContentWidth() - 12, 16, getContentX() + 6, getContentY() + 15);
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
			super(material, Stream.concat(Stream.of(search), picks.stream()).toList());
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
			label(g, material.label, 5, Ui.TEXT);
			Ui.textRight(g, material.text(), getContentX() + getContentWidth() - 6, getContentY() + 5, Ui.DIM);
			search.setRectangle(getContentWidth() - 12, 16, getContentX() + 6, getContentY() + 18);
			search.render(g, mouseX, mouseY, delta);
			for (int i = 0; i < SHOWN; i++) {
				picks.get(i).setRectangle(getContentWidth() - 12, LINE - 1, getContentX() + 6, getContentY() + 38 + i * LINE);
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
			if (block == material.get()) {
				Ui.outline(g, getX(), getY(), width, height, 4, Ui.ACCENT, Ui.RAISED);
			} else if (isHovered() || Ui.showsFocus(isFocused())) {
				Ui.box(g, getX(), getY(), width, height, 4, Ui.RAISED);
			}
			g.renderItem(new ItemStack(block), getX() + 4, getY());
			Ui.text(g, Ui.cut(getMessage().getString(), width - 28), getX() + 24, getY() + 5, Ui.TEXT);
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
		}

		@Override
		protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float delta) {
			if (Ui.showsFocus(isFocused())) {
				Ui.outline(g, getX(), getY(), width, height, 5, Ui.ACCENT, 0xFF171A21);
			} else if (isHovered()) {
				Ui.box(g, getX(), getY(), width, height, 5, 0x12FFFFFF);
			}
			int textY = setting instanceof Setting.Num ? getY() + 5 : getY() + (height - 8) / 2;
			Ui.text(g, setting.label, getX() + 6, textY, Ui.TEXT);
			int right = getRight() - 6;
			switch (setting) {
				case Setting.Bool bool -> {
					int y = getY() + (height - 12) / 2;
					Ui.box(g, right - 22, y, 22, 12, 6, bool.get() ? Ui.ACCENT : Ui.LINE);
					Ui.dot(g, bool.get() ? right - 10 : right - 20, y + 2, 8, bool.get() ? Ui.WHITE : Ui.DIM);
				}
				case Setting.Choice<?> choice -> {
					int size = Ui.font().width(choice.text()) + 12;
					Ui.box(g, right - size, getY() + (height - 14) / 2.0, size, 14, 4, Ui.RAISED);
					Ui.text(g, choice.text(), right - size + 6, textY, Ui.ACCENT);
				}
				case Setting.Num num -> {
					int y = getY() + 24;
					int low = x(num, num.range ? num.lo() : num.min);
					int high = x(num, num.hi());
					Ui.box(g, left(), y - 1, track(), 2, 1, Ui.LINE);
					Ui.box(g, low, y - 1, high - low, 2, 1, Ui.ACCENT);
					if (num.range) {
						Ui.dot(g, low - KNOB, y - KNOB, 2 * KNOB, Ui.WHITE);
					}
					Ui.dot(g, high - KNOB, y - KNOB, 2 * KNOB, Ui.WHITE);
				}
				default -> {
				}
			}
		}

		private int left() {
			return getX() + 6 + KNOB;
		}

		private int track() {
			return width - 12 - 2 * KNOB;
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
			output.add(NarratedElementType.HINT, Component.literal(setting.help));
		}
	}
}
