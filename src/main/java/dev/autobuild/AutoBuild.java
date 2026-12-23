package dev.autobuild;

import com.mojang.blaze3d.platform.InputConstants;
import dev.autobuild.gui.BuilderScreen;
import java.util.Random;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AutoBuild implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("AutoBuild");
	private static final KeyMapping.Category KEYS = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("autobuild", "keys"));
	private static KeyMapping toggle;
	private static KeyMapping menu;
	private static Config config;
	private static Builder builder;

	@Override
	public void onInitializeClient() {
		config = new Config(FabricLoader.getInstance().getConfigDir().resolve("autobuild.json"));
		config.load();
		toggle = key("toggle", GLFW.GLFW_KEY_H);
		menu = key("menu", GLFW.GLFW_KEY_B);
		KeyMapping cancel = key("cancel", InputConstants.UNKNOWN.getValue());
		ClientTickEvents.START_CLIENT_TICK.register(mc -> {
			while (toggle.consumeClick()) {
				builder().toggle();
			}
			while (cancel.consumeClick()) {
				builder().cancel("Cancelled");
			}
			while (menu.consumeClick()) {
				mc.setScreen(new BuilderScreen(config, builder()));
			}
			builder().tick();
		});
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> level.isClientSide() && hand == InteractionHand.MAIN_HAND && builder().takesClick(hit)
			? InteractionResult.FAIL : InteractionResult.PASS);
		WorldRenderEvents.END_EXTRACTION.register(context -> builder().frame());
		HudElementRegistry.replaceElement(VanillaHudElements.CHAT, chat -> (graphics, delta) -> Hud.renderChat(graphics, builder(), () -> chat.render(graphics, delta)));
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("autobuild", "status"), (graphics, delta) -> Hud.render(graphics, builder()));
		ClientPlayConnectionEvents.DISCONNECT.register((listener, mc) -> mc.execute(() -> builder().cancel("Stopped: you left the world")));
	}

	private static KeyMapping key(String name, int code) {
		return KeyBindingHelper.registerKeyBinding(new KeyMapping("key.autobuild." + name, InputConstants.Type.KEYSYM, code, KEYS));
	}

	/** Made on first use, because the game's options do not exist yet while mods load. */
	public static Builder builder() {
		if (builder == null) {
			builder = new Builder(config, new Random());
		}
		return builder;
	}

	/** Only with the Debug option on. */
	static void debug(String message, Object... values) {
		if (config != null && config.debug.get()) {
			LOG.info("[debug] " + message, values);
		}
	}

	public static Config config() {
		return config;
	}

	public static String toggleKey() {
		return toggle.getTranslatedKeyMessage().getString();
	}
}
