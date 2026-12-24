package dev.autobuild.gui;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** A question with yes and no. */
public final class AskScreen extends Screen {
	private static final int PAD = 14;
	private static final int BUTTON = 20;

	private final String text;
	private final String yes;
	private final Consumer<Boolean> answer;
	private int wide;
	private int tall;
	private int left;
	private int top;

	public AskScreen(String title, String text, String yes, Consumer<Boolean> answer) {
		super(Component.literal(title));
		this.text = text;
		this.yes = yes;
		this.answer = answer;
	}

	@Override
	protected void init() {
		wide = Math.min(290, width - 16);
		tall = PAD + 18 + Ui.wrapHeight(text, wide - 2 * PAD) + 10 + BUTTON + PAD;
		left = (width - wide) / 2;
		top = Math.max(0, (height - tall) / 2);
		int half = (wide - 2 * PAD - 6) / 2;
		int y = top + tall - PAD - BUTTON;
		// Both look the same: neither answer is the one to click without reading.
		addRenderableWidget(new Ui.Push(yes, left + PAD, y, half, BUTTON, false, () -> answer.accept(true)));
		addRenderableWidget(new Ui.Push("Cancel", left + PAD + half + 6, y, half, BUTTON, false, this::onClose));
	}

	@Override
	public Component getNarrationMessage() {
		return CommonComponents.joinForNarration(super.getNarrationMessage(), Component.literal(text));
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
		super.render(g, mouseX, mouseY, delta);
		Ui.title(g, getTitle().getString(), left + PAD, top + PAD, wide - 2 * PAD);
		Ui.wrap(g, text, left + PAD, top + PAD + 18, wide - 2 * PAD, Ui.DIM);
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
		g.fill(0, 0, width, height, 0x70080A0E);
		Ui.box(g, left, top, wide, tall, 8, Ui.CARD);
	}

	/** Escape is a no. */
	@Override
	public void onClose() {
		answer.accept(false);
	}
}
