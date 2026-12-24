package dev.autobuild.gui;

import dev.autobuild.AutoBuild;
import dev.autobuild.Builder;
import dev.autobuild.Config;
import dev.autobuild.Plan;
import dev.autobuild.Setting;
import fi.dy.masa.litematica.gui.GuiMainMenu;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.malilib.gui.GuiBase;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Settings on the left, the current build on the right. */
public final class BuilderScreen extends Screen {
	private static final int GAP = 8;
	private static final int PAD = 10;
	private static final int HEADER = 30;
	private static final int BUTTON = 20;
	private static final int WIDEST = 230;
	private static final int TALLEST = 420;
	private static final String RULES = "Only for single player and for servers whose rules allow automatic building.";

	private final Config config;
	private final Builder builder;
	private Rows rows;
	private Button run;
	private Button cancel;
	/** The size of each of the two cards, and where they start. */
	private int wide;
	private int tall;
	private int left;
	private int right;
	private int top;

	public BuilderScreen(Config config, Builder builder) {
		super(Component.literal("Schematic Builder"));
		this.config = config;
		this.builder = builder;
	}

	@Override
	protected void init() {
		double scroll = rows == null ? 0 : rows.scrollAmount();
		wide = Math.min(WIDEST, (width - 3 * GAP) / 2);
		tall = Math.min(TALLEST, height - 2 * GAP);
		left = (width - 2 * wide - GAP) / 2;
		right = left + wide + GAP;
		top = (height - tall) / 2;
		rows = addRenderableWidget(new Rows());
		rows.setScrollAmount(scroll);
		addRenderableWidget(new Ui.Push("Reset", left + wide - PAD - 38, top + 7, 38, 17, false, () -> minecraft.setScreen(new AskScreen("Reset all settings?",
			"Every Schematic Builder option goes back to its default.", "Reset", yes -> {
				if (yes) {
					config.all.forEach(Setting::reset);
				}
				minecraft.setScreen(this);
			}))));
		String key = "Key: " + AutoBuild.toggleKey();
		int size = Math.min(Ui.font().width(key) + 12, wide / 3);
		addRenderableWidget(new Ui.Push(key, right + wide - PAD - size, top + 7, size, 17, false, () -> minecraft.setScreen(new KeyBindsScreen(this, minecraft.options))));
		int half = (wide - 2 * PAD - 6) / 2;
		int y = top + tall - PAD - 2 * BUTTON - 6;
		run = addRenderableWidget(new Ui.Push("", right + PAD, y, half, BUTTON, true, () -> {
			// The build only runs while no menu is open.
			if (builder.state() != Builder.State.RUNNING) {
				onClose();
			}
			builder.toggle();
		}));
		cancel = addRenderableWidget(new Ui.Push("Cancel build", right + PAD + half + 6, y, half, BUTTON, false, () -> builder.cancel("Cancelled")));
		addRenderableWidget(new Ui.Push("Load or move a schematic", right + PAD, y + BUTTON + 6, 2 * half + 6, BUTTON, false, () -> GuiBase.openGui(new GuiMainMenu())));
		tick();
	}

	@Override
	public void tick() {
		rows.update();
		run.setMessage(Component.literal(switch (builder.state()) {
			case OFF -> "Start";
			case RUNNING -> "Pause";
			case PAUSED -> "Resume";
		}));
		cancel.active = builder.state() != Builder.State.OFF;
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
		super.render(g, mouseX, mouseY, delta);
		Ui.title(g, getTitle().getString(), left + PAD, top + 12, wide - 2 * PAD - 44);
		renderBuild(g);
		SettingRow row = rows.about();
		if (row != null) {
			renderHelp(g, row);
		}
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
		g.fill(0, 0, width, height, 0x70080A0E);
		for (int x : new int[] {left, right}) {
			Ui.box(g, x, top, wide, tall, 8, Ui.CARD);
			g.fill(x + PAD, top + HEADER, x + wide - PAD, top + HEADER + 1, Ui.RAISED);
		}
	}

	/** Beside the option, over the other card. */
	private void renderHelp(GuiGraphics g, SettingRow row) {
		String help = row.setting instanceof Setting.Num num ? num.help + " From " + Setting.Num.show(num.min) + " to " + Setting.Num.show(num.max) + "." : row.setting.help;
		int inner = wide - 2 * PAD;
		int size = Ui.wrapHeight(help, inner) + 27;
		int y = Math.max(top, Math.min(row.getY(), top + tall - size));
		// Above the texts and items of the card below it.
		g.nextStratum();
		Ui.outline(g, right, y, wide, size, 8, Ui.LINE, 0xFF1D212A);
		Ui.title(g, row.setting.label, right + PAD, y + 9, inner);
		Ui.wrap(g, help, right + PAD, y + 23, inner, Ui.DIM);
	}

	private void renderBuild(GuiGraphics g) {
		Plan plan = builder.plan();
		int x = right + PAD;
		int inner = wide - 2 * PAD;
		int bottom = top + tall - PAD - 2 * BUTTON - 6 - 8;
		Ui.title(g, plan == null ? "Build" : plan.placement.getName(), x, top + 12, inner - wide / 3 - 4);
		int y = top + HEADER + 10;
		boolean problem = builder.isProblem();
		String status = builder.status();
		if (builder.state() == Builder.State.OFF) {
			List<SchematicPlacement> here = Plan.placementsAt(minecraft.player.blockPosition());
			problem = here.size() > 1;
			status = problem ? Builder.OVERLAP : here.isEmpty() ? "Load a schematic, then stand inside its placement and press Start." : "Ready to build: " + here.getFirst().getName();
		}
		Ui.dot(g, x, y + 1, 6, problem ? Ui.RED : builder.state() == Builder.State.RUNNING ? Ui.GREEN : Ui.ACCENT);
		y = Ui.wrap(g, status, x + 11, y, inner - 11, problem ? Ui.RED : Ui.TEXT) + 6;
		if (plan != null && plan.isReady() && !plan.cells.isEmpty()) {
			int total = plan.cells.size();
			int done = plan.done();
			Ui.bar(g, x, y, inner, 5, (double) done / total, Ui.ACCENT);
			y += 10;
			Ui.text(g, done + " of " + total + " blocks", x, y, Ui.DIM);
			Ui.textRight(g, done * 100L / total + "%", x + inner, y, Ui.TEXT);
			y += 13;
			if (plan.wrong() > 0) {
				y = Ui.wrap(g, "Different in the world: " + plan.wrong() + ". AutoBuild never breaks blocks.", x, y, inner, Ui.RED) + 2;
			}
			List<ItemStack> missing = builder.missing();
			if (!missing.isEmpty() && y + 33 < bottom) {
				Ui.text(g, "Missing materials", x, y + 5, Ui.ACCENT);
				y += 17;
			}
			for (ItemStack stack : missing) {
				if (y + 18 > bottom) {
					break;
				}
				String count = String.valueOf(stack.getCount());
				g.renderItem(stack, x, y);
				Ui.text(g, Ui.cut(stack.getItemName().getString(), inner - 28 - Ui.font().width(count)), x + 21, y + 4, Ui.TEXT);
				Ui.textRight(g, count, x + inner, y + 4, Ui.DIM);
				y += 18;
			}
		}
		int size = Ui.wrapHeight(RULES, inner);
		if (y + size + 4 < bottom) {
			Ui.wrap(g, RULES, x, bottom - size, inner, Ui.DIM);
		}
	}

	@Override
	public void removed() {
		config.save();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private final class Rows extends ContainerObjectSelectionList<SettingRow> {
		private final Map<Setting, SettingRow> made = new HashMap<>();
		private List<Setting> shown = List.of();

		Rows() {
			super(BuilderScreen.this.minecraft, wide - 4, tall - HEADER - 1 - 6, top + HEADER + 1, 22);
			setX(left + 2);
			centerListVertically = false;
			update();
		}

		/** Options that belong to another one only show while that one is on. */
		void update() {
			List<Setting> now = config.all.stream().filter(config::isShown).toList();
			if (!now.equals(shown)) {
				shown = now;
				clearEntries();
				now.forEach(setting -> {
					if (config.headings.containsKey(setting)) {
						addEntry(new SettingRow.Heading(config.headings.get(setting)), SettingRow.Heading.HEIGHT);
					}
					addEntry(made.computeIfAbsent(setting, SettingRow::of), SettingRow.height(setting));
				});
				setScrollAmount(scrollAmount());
			}
		}

		/** The option below the mouse, or the one that the keyboard is on. */
		SettingRow about() {
			SettingRow row = minecraft.getLastInputType().isKeyboard() ? isFocused() ? getFocused() : null : getHovered();
			return row == null || row.setting == null ? null : row;
		}

		@Override
		public int getRowWidth() {
			return width - 14;
		}

		@Override
		public int getRowLeft() {
			return getX() + 4;
		}

		@Override
		protected int scrollBarX() {
			return getRight() - 7;
		}

		@Override
		protected void renderScrollbar(GuiGraphics g, int mouseX, int mouseY) {
			if (scrollbarVisible()) {
				Ui.box(g, scrollBarX() + 2, scrollBarY(), 3, scrollerHeight(), 1.5, isOverScrollbar(mouseX, mouseY) ? Ui.DIM : Ui.LINE);
			}
		}

		@Override
		protected void renderListBackground(GuiGraphics g) {
		}

		@Override
		protected void renderListSeparators(GuiGraphics g) {
		}
	}
}
