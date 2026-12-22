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
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** Settings on the left, the current build on the right. */
public final class BuilderScreen extends Screen {
	private static final int GAP = 6;
	private static final int HEADER = 25;
	private static final int BUTTON = 18;
	private static final int BACK = 0xF0101210;
	private static final int HEAD = 0xFF1E201E;
	private static final int TEXT = 0xFFD8D8D8;
	private static final int GREY = 0xFF9A9A9A;
	private static final int RED = 0xFFFF6B6B;
	private static final String RULES = "Only for single player and for servers whose rules allow automatic building.";

	private final Config config;
	private final Builder builder;
	private Rows rows;
	private Button run;
	private Button cancel;
	private int panel;

	public BuilderScreen(Config config, Builder builder) {
		super(Component.literal("Schematic Builder"));
		this.config = config;
		this.builder = builder;
	}

	@Override
	protected void init() {
		double scroll = rows == null ? 0 : rows.scrollAmount();
		panel = Math.min(210, (width - 3 * GAP) / 2);
		rows = addRenderableWidget(new Rows());
		rows.setScrollAmount(scroll);
		addRenderableWidget(Button.builder(Component.literal(AutoBuild.toggleKey()), b -> minecraft.setScreen(new KeyBindsScreen(this, minecraft.options)))
			.bounds(GAP + panel - 52, GAP + 4, 30, BUTTON).tooltip(Tooltip.create(Component.literal("Start, pause and resume key. Click to change the keys"))).build());
		addRenderableWidget(Button.builder(Component.literal("⋮"), b -> minecraft.setScreen(new ConfirmScreen(yes -> {
			if (yes) {
				config.all.forEach(Setting::reset);
			}
			minecraft.setScreen(this);
		}, Component.literal("Reset all settings?"), Component.literal("Every Schematic Builder option goes back to its default."))))
			.bounds(GAP + panel - 20, GAP + 4, 16, BUTTON).tooltip(Tooltip.create(Component.literal("Reset all settings"))).build());
		int x = 2 * GAP + panel;
		int half = (panel - 3 * 4) / 2;
		int y = height - GAP - 2 * (BUTTON + 4);
		run = addRenderableWidget(Button.builder(Component.empty(), b -> {
			// The build only runs while no menu is open.
			if (builder.state() != Builder.State.RUNNING) {
				onClose();
			}
			builder.toggle();
		}).bounds(x + 4, y, half, BUTTON).build());
		cancel = addRenderableWidget(Button.builder(Component.literal("Cancel build"), b -> builder.cancel("Cancelled")).bounds(x + 8 + half, y, half, BUTTON).build());
		addRenderableWidget(Button.builder(Component.literal("Load or move a schematic"), b -> GuiBase.openGui(new GuiMainMenu()))
			.bounds(x + 4, y + BUTTON + 4, panel - 8, BUTTON).tooltip(Tooltip.create(Component.literal("Opens the Litematica menu"))).build());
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
		g.drawString(font, title, GAP + 8, GAP + 9, TEXT, false);
		renderBuild(g, 2 * GAP + panel);
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
		for (int x : new int[] {GAP, 2 * GAP + panel}) {
			g.fill(x, GAP, x + panel, height - GAP, BACK);
			g.fill(x, GAP, x + panel, GAP + HEADER, HEAD);
		}
	}

	private void renderBuild(GuiGraphics g, int x) {
		Plan plan = builder.plan();
		int left = x + 8;
		int inner = panel - 16;
		int bottom = height - GAP - 2 * (BUTTON + 4) - 4;
		g.drawString(font, font.plainSubstrByWidth(plan == null ? "Build" : plan.placement.getName(), inner), left, GAP + 9, TEXT, false);
		int y = GAP + HEADER + 6;
		boolean problem = builder.isProblem();
		String status = builder.status();
		if (builder.state() == Builder.State.OFF) {
			List<SchematicPlacement> here = Plan.placementsAt(minecraft.player.blockPosition());
			problem = here.size() > 1;
			status = problem ? Builder.OVERLAP : here.isEmpty() ? "Load a schematic, then stand inside its placement and press Start." : "Ready to build: " + here.getFirst().getName();
		}
		y = text(g, status, left, y, inner, problem ? RED : TEXT) + 4;
		if (plan != null && plan.isReady() && !plan.cells.isEmpty()) {
			int total = plan.cells.size();
			int done = total - plan.left() - plan.wrong();
			g.fill(left, y, left + inner, y + 3, 0xFF343734);
			g.fill(left, y, left + (int) ((long) inner * done / total), y + 3, 0xFFF4F4F4);
			y = text(g, done + " of " + total + " blocks, " + done * 100L / total + "%", left, y + 7, inner, GREY);
			if (plan.wrong() > 0) {
				y = text(g, "Different in the world: " + plan.wrong() + ". AutoBuild never breaks blocks.", left, y, inner, RED);
			}
			List<ItemStack> missing = builder.missing();
			if (!missing.isEmpty()) {
				y = text(g, "Missing materials", left, y + 4, inner, TEXT) + 1;
			}
			for (ItemStack stack : missing) {
				if (y + 17 > bottom) {
					break;
				}
				g.renderItem(stack, left, y);
				g.drawString(font, font.plainSubstrByWidth(stack.getCount() + " " + stack.getItemName().getString(), inner - 20), left + 20, y + 4, GREY, false);
				y += 17;
			}
		}
		int lines = font.split(Component.literal(RULES), inner).size();
		if (y + lines * 10 + 4 < bottom) {
			text(g, RULES, left, bottom - lines * 10, inner, GREY);
		}
	}

	private int text(GuiGraphics g, String text, int x, int y, int width, int color) {
		for (FormattedCharSequence line : font.split(Component.literal(text), width)) {
			g.drawString(font, line, x, y, color, false);
			y += 10;
		}
		return y;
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
			super(BuilderScreen.this.minecraft, panel, BuilderScreen.this.height - 2 * GAP - HEADER, GAP + HEADER, 22);
			setX(GAP);
			centerListVertically = false;
			update();
		}

		/** Options that belong to another one only show while that one is on. */
		void update() {
			List<Setting> now = config.all.stream().filter(config::isShown).toList();
			if (!now.equals(shown)) {
				shown = now;
				clearEntries();
				now.forEach(setting -> addEntry(made.computeIfAbsent(setting, SettingRow::of), SettingRow.height(setting)));
				setScrollAmount(scrollAmount());
			}
		}

		@Override
		public int getRowWidth() {
			return width - 12;
		}

		@Override
		public int getRowLeft() {
			return getX() + 3;
		}

		@Override
		protected int scrollBarX() {
			return getRight() - 7;
		}

		@Override
		protected void renderListBackground(GuiGraphics g) {
		}

		@Override
		protected void renderListSeparators(GuiGraphics g) {
		}
	}
}
