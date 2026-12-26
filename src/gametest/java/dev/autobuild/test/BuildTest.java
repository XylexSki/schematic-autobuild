package dev.autobuild.test;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import dev.autobuild.AutoBuild;
import dev.autobuild.Builder;
import dev.autobuild.Builder.State;
import dev.autobuild.Clicks;
import dev.autobuild.Config;
import dev.autobuild.Fit;
import dev.autobuild.Plan;
import dev.autobuild.gui.AskScreen;
import dev.autobuild.gui.BuilderScreen;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.AbstractScrollArea;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CrafterScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.CuboidGizmo;
import net.minecraft.gizmos.LineGizmo;
import net.minecraft.gizmos.SimpleGizmoCollector;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/** Plays a real client: every test builds a real Litematica placement and then checks the blocks on the server. */
public final class BuildTest implements FabricClientGameTest {
	private static final int GROUND = -60;
	private static volatile boolean refuse;

	private ClientGameTestContext context;
	private TestServerContext server;
	private int nextX;
	private float lastYaw;
	private float lastPitch;
	private int turns;
	/** Ticks in which the camera turned at all. */
	private volatile int moves;
	private volatile String badCamera;
	/** Degrees in one tick. */
	private volatile double fastest;
	/** Commands of the player. */
	private final List<String> sent = new CopyOnWriteArrayList<>();
	/** What the mod wrote into the chat. */
	private final List<Component> chat = new CopyOnWriteArrayList<>();
	private volatile boolean sprinted;
	private volatile double lowest;
	private volatile BlockPos viewBlock;
	private volatile int viewTicks;
	private float viewYaw;
	private float viewPitch;
	/** The view before a click with easy place, and how far the camera ever was from it. */
	private volatile float easyYaw;
	private volatile float easyPitch;
	private volatile double moved;
	/** Another mod that turns pistons: this many ticks after it took a click, it clicks itself. Below 0 it is not there. */
	private volatile int otherModTicks = -1;
	private BlockHitResult taken;
	private Vec3 takenFrom;
	private int takenFor;
	private boolean otherModClicks;
	private volatile int clicksTaken;
	/** The tick of each click of AutoBuild and the block it was for. */
	private final List<Map.Entry<Integer, BlockState>> clicks = new CopyOnWriteArrayList<>();
	private volatile String crouched;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (!refuse || level.isClientSide()) {
				return InteractionResult.PASS;
			}
			// Like protection plugins do, so the client gets its items back.
			player.containerMenu.sendAllDataToRemote();
			return InteractionResult.FAIL;
		});
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> level.isClientSide() && hand == InteractionHand.MAIN_HAND ? watchClick(player, hit) : InteractionResult.PASS);
		ClientTickEvents.START_CLIENT_TICK.register(this::otherMod);
		FakeMarket.register();
		ClientSendMessageEvents.COMMAND.register(sent::add);
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay && message.getString().startsWith("[AutoBuild]")) {
				chat.add(message);
			}
		});
		HardServer.register();
		ClientTickEvents.END_CLIENT_TICK.register(this::watchCamera);
		ClientTickEvents.END_CLIENT_TICK.register(this::watchView);
		ClientTickEvents.END_CLIENT_TICK.register(mc -> moved = mc.player == null ? 0
			: Math.max(moved, Math.hypot(Mth.wrapDegrees(mc.player.getYRot() - easyYaw), mc.player.getXRot() - easyPitch)));
		// Slow drawing would starve the server, which then never finishes loading the world.
		context.getInput().resizeWindow(320, 240);
		context.runOnClient(mc -> mc.options.menuBackgroundBlurriness().set(0));
		String only = System.getProperty("autobuild.only", System.getenv().getOrDefault("ONLY", ""));
		Map<String, Runnable> tests = new LinkedHashMap<>();
		tests.put("directions", this::directions);
		tests.put("edge", this::narrowWall);
		tests.put("multi", this::blocksWithSeveralItems);
		tests.put("house", this::house);
		tests.put("turned", this::turnedPlacements);
		tests.put("overlap", this::overlapAndOutside);
		tests.put("missing", this::missingMaterials);
		tests.put("pause", this::pauseResumeCancel);
		tests.put("refused", this::refusedByServer);
		tests.put("wrong", this::neverBreaks);
		tests.put("printer", this::printerDoesNotWalk);
		tests.put("creative", this::creative);
		tests.put("hold", this::holdsTheView);
		tests.put("menu", this::menuRows);
		tests.put("food", this::eatsAndBuysFood);
		tests.put("market", this::ordersThenAuction);
		tests.put("careful", this::careful);
		tests.put("leftover", this::closesMenusBeforeBuilding);
		tests.put("family", this::cheaperColor);
		tests.put("give", this::giveCommands);
		tests.put("homes", this::homes);
		tests.put("support", this::supports);
		tests.put("floating", this::fewSupports);
		tests.put("pillars", this::pillars);
		tests.put("layer", this::startsWhereThePlayerStands);
		tests.put("resume", this::resumesWhereThePlayerStands);
		tests.put("flick", this::flicksToTurnedBlocks);
		tests.put("steak", this::giveInsteadOfAuctions);
		tests.put("outline", this::outlinesTheNextBlock);
		tests.put("team", this::teamColors);
		tests.put("easy", this::easyPlace);
		tests.put("clicks", this::easyPlaceClicks);
		tests.put("facing", this::buildsWithEasyPlace);
		tests.put("other", this::anotherModTurnsBlocks);
		tests.put("delay", this::delaysDirectionalBlocks);
		tests.put("dense", this::dense);
		tests.put("distant", this::walksToDistantBlocks);
		tests.put("order", this::blockOrder);
		tests.put("walks", this::walksLittle);
		tests.put("stair", this::startsOnTheLowHalfOfAStair);
		tests.put("parkour", this::parkour);
		tests.put("water", this::swims);
		tests.put("bridge", this::bridges);
		tests.put("climb", this::climbs);
		tests.put("sell", this::sells);
		tests.put("trip", this::buysEverythingAtOnce);
		tests.put("again", this::buysAgainFromTheOpenList);
		tests.put("pages", this::looksAtTheNextPages);
		tests.put("wait", this::waitsOnTheOrderPages);
		tests.put("around", this::buysOnlyForTheBlocksAround);
		tests.put("chests", this::findsTheChestOfAnOrder);
		tests.put("messages", this::messagesStayOutOfTheChat);
		tests.put("potion", this::drinksSpeed);
		tests.put("away", this::whileThePlayerIsAway);
		if (!only.equals("server")) {
			try (TestSingleplayerContext world = context.worldBuilder().create()) {
				server = world.getServer();
				world.getClientWorld().waitForChunksRender();
				command("gamemode survival @a");
				tests.forEach((name, test) -> {
					if (only.isEmpty() || only.contains(name)) {
						long start = System.currentTimeMillis();
						fresh();
						draw(false);
						test.run();
						check(badCamera == null, "camera: " + badCamera);
						draw(true);
						System.out.println("PASSED " + name + " in " + (System.currentTimeMillis() - start) / 1000.0 + " s");
					}
				});
				System.out.println("CHECKED camera in " + turns + " ticks with a turn");
				if (only.isEmpty() || only.contains("leave")) {
					fresh();
					command("give @a stone 1");
					Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone");
					start(place("leave", blocks, at(nextX, GROUND, 0)), at(nextX + 1, GROUND, 1));
					waitFor(() -> status().contains("Missing 1 Stone"), "leave is half done");
				}
			}
			check(state() == State.OFF, "leaving the world must stop the build, but it is " + state());
			System.out.println("PASSED stops after leaving the world");
		}
		if (only.isEmpty() || only.contains("trouble")) {
			Properties port = new Properties();
			port.setProperty("server-port", "25566");
			try (TestDedicatedServerContext dedicated = context.worldBuilder().createServer(port); TestServerConnection connection = dedicated.connect()) {
				server = dedicated;
				connection.getClientWorld().waitForChunksRender();
				server.runOnServer(s -> HardServer.addLag(s.getPlayerList().getPlayers().getFirst()));
				context.runOnClient(mc -> AutoBuild.config().allowedServers.add(mc.getCurrentServer() == null ? "this server" : mc.getCurrentServer().ip));
				useKey(true);
				for (HardServer.Trouble trouble : List.of(HardServer.Trouble.NONE, HardServer.Trouble.LAG, HardServer.Trouble.SLOW)) {
					easyPlaceWith(trouble);
					buildWith(trouble);
				}
				pushedAround();
				easyPlaceOnStrictServer();
				HardServer.trouble = HardServer.Trouble.NONE;
				useKey(false);
			}
		}
		if (only.isEmpty() || only.contains("server")) {
			try {
				dedicatedServer();
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
	}

	// ---- tests ----

	private void directions() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		String[] sides = {"north", "south", "east", "west", "up", "down"};
		// A wall with a stair. The blocks high on its sides need a player on top of it, or below it looking up.
		for (int x = 0; x < 21; x++) {
			for (int y = 0; y <= Math.min(3, x); y++) {
				blocks.put(at(x, y, 4), "stone");
			}
		}
		for (int i = 0; i < 6; i++) {
			// A ledge to click on, except where the player has to look up.
			String ledge = sides[i].equals("down") ? "air" : "stone";
			blocks.put(at(3 * i + 3, 2, 5), ledge);
			blocks.put(at(3 * i + 5, 2, 3), ledge);
			blocks.put(at(3 * i + 3, 2, 3), sides[i].equals("up") ? "air" : "stone");
			if (sides[i].equals("south")) {
				// A step, because the builder only stands in the middle of a block and the wall top is too close.
				blocks.put(at(3 * i + 5, 3, 5), "stone");
			}
			blocks.put(at(3 * i + 3, 3, 5), "piston[facing=" + sides[i] + "]");
			blocks.put(at(3 * i + 3, 3, 3), "observer[facing=" + sides[i] + "]");
			blocks.put(at(3 * i + 5, 3, 3), "dispenser[facing=" + sides[i] + "]");
		}
		for (int i = 0; i < 4; i++) {
			blocks.put(at(3 * i, 0, 12), "oak_stairs[facing=" + sides[i] + ",half=bottom]");
			// Upside-down stairs are placed against the block they lead to, trapdoors against the one they hang on.
			Direction side = Direction.byName(sides[i]);
			blocks.put(at(3 * i + 1, 0, 28), "oak_stairs[facing=" + sides[i] + ",half=top]");
			blocks.put(at(3 * i + 1, 0, 28).relative(side), "stone");
			blocks.put(at(3 * i, 0, 16), "repeater[facing=" + sides[i] + ",delay=" + (i + 1) + "]");
			blocks.put(at(3 * i, 0, 18), "furnace[facing=" + sides[i] + "]");
			blocks.put(at(3 * i + 1, 0, 32), "oak_trapdoor[facing=" + sides[i] + ",half=" + (i < 2 ? "top" : "bottom") + ",open=" + (i % 2 == 0) + "]");
			blocks.put(at(3 * i + 1, 0, 32).relative(side.getOpposite()), "stone");
			blocks.put(at(3 * i, 0, 22), "oak_door[facing=" + sides[i] + ",half=lower,hinge=" + (i < 2 ? "left" : "right") + "]");
			blocks.put(at(3 * i, 1, 22), "oak_door[facing=" + sides[i] + ",half=upper,hinge=" + (i < 2 ? "left" : "right") + "]");
			blocks.put(at(3 * i, 0, 24), "white_banner[rotation=" + 4 * i + "]");
		}
		int x = 13;
		for (String axis : new String[] {"x", "y", "z"}) {
			// A log takes the direction of the face it is placed on.
			blocks.put(at(x, 0, 12), axis.equals("z") ? "air" : "stone");
			blocks.put(at(x + 1, 0, 11), axis.equals("z") ? "stone" : "air");
			blocks.put(at(x + 1, 0, 12), "oak_log[axis=" + axis + "]");
			x += 3;
		}
		blocks.put(at(13, 0, 14), "stone");
		blocks.put(at(14, 0, 14), "wall_torch[facing=east]");
		blocks.put(at(13, 0, 15), "hopper[facing=north]");
		blocks.put(at(16, 0, 14), "hopper[facing=down]");
		blocks.put(at(18, 0, 14), "torch");
		blocks.put(at(13, 0, 18), "stone");
		blocks.put(at(13, 0, 19), "stone_button[face=wall,facing=south]");
		blocks.put(at(13, 1, 18), "lever[face=floor,facing=west]");
		blocks.put(at(12, 0, 18), "ladder[facing=west]");
		blocks.put(at(16, 0, 18), "comparator[facing=east,mode=subtract]");
		blocks.put(at(16, 0, 20), "chest[facing=north,type=left]");
		blocks.put(at(17, 0, 20), "chest[facing=north,type=right]");
		blocks.put(at(16, 0, 22), "chest[facing=south,type=single]");
		blocks.put(at(17, 0, 22), "chest[facing=south,type=single]");
		blocks.put(at(14, 0, 24), "red_bed[facing=east,part=foot]");
		blocks.put(at(15, 0, 24), "red_bed[facing=east,part=head]");
		buildAll("directions", blocks);
	}

	/** Blocks on flat ground that no own view turns right, such as upside-down pistons. Auto Build has easy place turn them. */
	/** Easy place is off, but its blocks are clicked anyway. */
	private void anotherModTurnsBlocks() {
		SchematicPlacement alone = place("nobody turns", Map.of(at(1, 0, 1), "piston[facing=down]", at(3, 0, 3), "stone"), at(nextX, GROUND, 0));
		command("give @a piston 9");
		command("give @a stone 9");
		context.runOnClient(mc -> AutoBuild.config().withoutEasyPlace.set(true));
		start(alone, at(nextX + 3, GROUND, 1));
		finish("nobody turns");
		check(onServer(at(nextX + 1, GROUND, 1)).is(Blocks.PISTON) && onServer(at(nextX + 3, GROUND, 3)).is(Blocks.STONE), "a block is missing");
		check(status().contains("Different in the world: 1, first: Piston"), "the piston can only be wrong: " + status());

		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		String[] sides = {"down", "north", "up", "west", "down", "south", "up", "east"};
		for (int i = 0; i < 8; i++) {
			blocks.put(at(2 * i, 0, 0), "piston[facing=" + sides[i] + "]");
			blocks.put(at(2 * i, 0, 2), "stone");
		}
		for (boolean flick : new boolean[] {true, false}) {
			fresh();
			clicksTaken = 0;
			SchematicPlacement placement = place("other mod", blocks, at(nextX, GROUND, 0));
			give(blocks);
			context.runOnClient(mc -> {
				AutoBuild.config().withoutEasyPlace.set(true);
				AutoBuild.config().flick.set(flick);
			});
			otherModTicks = 8;
			start(placement, at(nextX + 1, GROUND, 1));
			finish("other mod");
			compare(placement);
			check(clicksTaken == 8, "the other mod got " + clicksTaken + " clicks for 8 pistons");
			check(flick || fastest <= AutoBuild.config().aimSpeed.hi() + 1, "turned " + fastest + " degrees at once");
		}

		// Too little time for the other mod: AutoBuild takes the piston for refused.
		fresh();
		SchematicPlacement early = place("confirms too early", blocks, at(nextX, GROUND, 0));
		give(blocks);
		context.runOnClient(mc -> {
			AutoBuild.config().withoutEasyPlace.set(true);
			AutoBuild.config().confirmTime.set(50, 50);
		});
		otherModTicks = 8;
		start(early, at(nextX + 1, GROUND, 1));
		waitFor(() -> state() == State.PAUSED, "the build pauses");
		check(status().contains("The server undid the last 3 blocks"), status());
		otherModTicks = -1;
	}

	/** Only blocks that turn with the view have the delay of their own, whoever turns them. */
	private void delaysDirectionalBlocks() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		String[] row = {"piston[facing=down]", "stone", "rail[shape=north_south]", "oak_slab[type=bottom]"};
		for (int i = 0; i < 12; i++) {
			blocks.put(at(i % 4, 0, i / 4 * 2), row[i % 4]);
		}
		for (String who : new String[] {"off", "easy place", "another mod"}) {
			fresh();
			SchematicPlacement placement = place("delay " + who, blocks, at(nextX, GROUND, 0));
			give(blocks);
			context.runOnClient(mc -> {
				AutoBuild.config().easyPlace.set(!who.equals("another mod"));
				AutoBuild.config().withoutEasyPlace.set(true);
				AutoBuild.config().directionalDelay.set(!who.equals("off"));
				AutoBuild.config().directionalTicks.set(30, 30);
			});
			otherModTicks = who.equals("another mod") ? 3 : -1;
			clicks.clear();
			start(placement, at(nextX + 1, GROUND, 1));
			finish("delay " + who);
			compare(placement);
			int[] shortest = {999, 999};
			for (int i = 1; i < clicks.size(); i++) {
				int kind = clicks.get(i - 1).getValue().is(Blocks.PISTON) || clicks.get(i - 1).getValue().is(Blocks.RAIL) ? 0 : 1;
				shortest[kind] = Math.min(shortest[kind], clicks.get(i).getKey() - clicks.get(i - 1).getKey());
			}
			System.out.println("CHECKED delay " + who + ": at least " + shortest[0] + " ticks after a piston or rail, " + shortest[1] + " after others");
			check(shortest[0] >= 30 != who.equals("off") && shortest[1] < 30, who + ": waited " + shortest[0] + " and " + shortest[1] + " ticks");
		}
	}

	private InteractionResult watchClick(Player player, BlockHitResult hit) {
		BlockPos pos = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, player.getMainHandItem(), hit).getClickedPos();
		Plan.Cell cell = AutoBuild.builder().plan() == null ? null : AutoBuild.builder().plan().cells.stream().filter(planned -> planned.pos.equals(pos)).findFirst().orElse(null);
		if (AutoBuild.builder().state() != State.RUNNING || cell == null || !player.getMainHandItem().is(cell.item)) {
			return InteractionResult.PASS;
		}
		if (!otherModClicks) {
			clicks.add(Map.entry(player.tickCount, cell.wanted));
		}
		BlockState clicked = player.level().getBlockState(hit.getBlockPos());
		if (Fit.hasDirection(cell.wanted) && !(cell.wanted.getBlock() instanceof ChestBlock) && player.isShiftKeyDown() && (AutoBuild.config().easyPlace.get() || AutoBuild.config().withoutEasyPlace.get()) && AutoBuild.config().mode.get() == Config.Mode.AUTO
			&& AutoBuild.config().stability.get() && (clicked.is(Blocks.STONE) || clicked.is(Blocks.GRASS_BLOCK))) {
			crouched = cell.wanted + " on " + clicked;
		}
		if (otherModTicks < 0 || otherModClicks || !cell.wanted.is(Blocks.PISTON)) {
			return InteractionResult.PASS;
		}
		clicksTaken++;
		taken = hit;
		takenFrom = player.getEyePosition();
		takenFor = otherModTicks;
		// A piston faces the player.
		Direction look = cell.wanted.getValue(BlockStateProperties.FACING).getOpposite();
		((LocalPlayer) player).connection.send(new ServerboundMovePlayerPacket.Rot(look.getAxis().isVertical() ? 5 : look.toYRot() + 5, look.getStepY() * -80, true, false));
		return InteractionResult.FAIL;
	}

	/** Its click fails when the player moved, crouched, turned or took another item. */
	private void otherMod(Minecraft mc) {
		if (taken == null || --takenFor > 0) {
			return;
		}
		if (mc.player != null && mc.player.getEyePosition().equals(takenFrom) && mc.player.getMainHandItem().is(Items.PISTON)) {
			otherModClicks = true;
			mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, taken);
			otherModClicks = false;
		}
		taken = null;
	}

	private void buildsWithEasyPlace() {
		SchematicPlacement placement = place("switched off", Map.of(at(1, 0, 1), "piston[facing=down]", at(5, 0, 5), "stone"), at(nextX, GROUND, 0));
		command("give @a piston 9");
		command("give @a stone 9");
		start(placement, at(nextX + 3, GROUND, 3));
		waitFor(() -> state() == State.PAUSED, "the build without easy place pauses");
		check(status().contains("needs Easy place") && placedOnServer(placement) == 1, "without easy place: " + status() + ", placed " + placedOnServer(placement));
		// Turned on, the same build goes on.
		context.runOnClient(mc -> AutoBuild.config().easyPlace.set(true));
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		finish("switched on");
		compare(placement);

		String[] sides = {"north", "south", "east", "west", "up", "down"};
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 6; i++) {
			blocks.put(at(2 * i, 0, 0), "piston[facing=" + sides[i] + "]");
			blocks.put(at(2 * i, 0, 3), "observer[facing=" + sides[i] + "]");
			blocks.put(at(2 * i, 0, 6), "dispenser[facing=" + sides[i] + "]");
			// On top of something, and side by side.
			blocks.put(at(i, 0, 9), "stone");
			blocks.put(at(i, 1, 9), "sticky_piston[facing=" + sides[i] + "]");
			blocks.put(at(i + 7, 0, 9), "chest[facing=north,type=single]");
			blocks.put(at(i + 7, 1, 9), "observer[facing=" + sides[5 - i] + "]");
		}
		for (int i = 0; i < 4; i++) {
			blocks.put(at(3 * i, 0, 12), "oak_stairs[facing=" + sides[i] + "]");
			blocks.put(at(3 * i, 0, 14), "repeater[facing=" + sides[i] + ",delay=" + (i + 1) + "]");
			blocks.put(at(3 * i, 0, 16), "white_banner[rotation=" + (4 * i + 1) + "]");
			blocks.put(at(3 * i, 0, 18), "crafter[orientation=" + List.of("down_east", "up_north", "west_up", "south_up").get(i) + "]");
		}
		for (Config.Mode mode : Config.Mode.values()) {
			fresh();
			context.runOnClient(mc -> {
				AutoBuild.config().easyPlace.set(true);
				AutoBuild.config().alwaysShift.set(mode == Config.Mode.AUTO);
				AutoBuild.config().mode.set(mode);
			});
			if (mode == Config.Mode.AUTO) {
				buildAll("facing " + mode, blocks);
				check(!context.computeOnClient(mc -> mc.options.keyShift.isDown()), "still crouches");
				continue;
			}
			// The printer never walks, so only what is in reach.
			Map<BlockPos, String> close = new LinkedHashMap<>();
			blocks.forEach((pos, block) -> {
				if (pos.getX() < 5 && pos.getZ() < 4) {
					close.put(pos, block);
				}
			});
			SchematicPlacement near = place("facing " + mode, close, at(nextX, GROUND, 0));
			give(close);
			start(near, at(nextX + 1, GROUND, 2));
			finish("facing " + mode);
			compare(near);
		}
	}

	/** Side by side in every direction, as in a farm. No pistons, because the observers would set them off. */
	private void dense() {
		context.runOnClient(mc -> AutoBuild.config().easyPlace.set(true));
		Random random = new Random(7);
		String[] sides = {"north", "south", "east", "west", "up", "down"};
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 75; i++) {
			String block = List.of("observer", "dispenser", "dropper", "barrel").get(random.nextInt(4));
			blocks.put(at(i % 5, i / 25, i / 5 % 5), block + "[facing=" + sides[random.nextInt(6)] + "]");
		}
		buildAll("dense", blocks);
	}

	/** The same on a server that makes it hard. */
	private void buildWith(HardServer.Trouble trouble) {
		fresh();
		context.runOnClient(mc -> AutoBuild.config().easyPlace.set(true));
		HardServer.trouble = trouble;
		buildAll("builder, " + trouble, Map.of(at(0, 0, 0), "piston[facing=down]", at(3, 0, 0), "piston[facing=west]", at(0, 0, 3), "observer[facing=down]",
			at(3, 0, 3), "observer[facing=east]", at(5, 0, 0), "stone", at(5, 0, 3), "oak_stairs[facing=north]"));
		HardServer.trouble = HardServer.Trouble.NONE;
	}

	private void blocksWithSeveralItems() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		blocks.put(at(0, 0, 0), "oak_slab[type=double]");
		blocks.put(at(2, 0, 0), "oak_slab[type=bottom]");
		blocks.put(at(4, 0, 0), "oak_slab[type=top]");
		blocks.put(at(5, 0, 0), "stone");
		blocks.put(at(6, 0, 0), "candle[candles=3]");
		blocks.put(at(8, 0, 0), "snow[layers=5]");
		blocks.put(at(0, 0, 3), "stone");
		blocks.put(at(0, 1, 3), "stone");
		blocks.put(at(1, 0, 3), "stone");
		blocks.put(at(2, 0, 3), "stone");
		blocks.put(at(2, 1, 3), "stone");
		blocks.put(at(1, 1, 3), "vine[west=true,east=true]");
		// The lantern hangs from a block one layer above it.
		blocks.put(at(5, 0, 3), "stone");
		blocks.put(at(5, 1, 3), "stone");
		blocks.put(at(5, 2, 3), "stone");
		blocks.put(at(6, 2, 3), "stone");
		blocks.put(at(6, 1, 3), "lantern[hanging=true]");
		blocks.put(at(8, 0, 3), "stone");
		blocks.put(at(8, 1, 3), "sand");
		blocks.put(at(9, 0, 6), "oak_sign[rotation=4]");
		buildAll("several", blocks);
	}

	/** The example from the examples folder. The builder has to walk around, climb with the walls and come down for the door. */
	private void house() {
		Path file = Path.of(System.getProperty("fabric.client.gametest.testModResourcesPath")).resolve("../../../examples/hut.litematic").normalize();
		if (!Files.exists(file)) {
			SchematicPlacement made = place("hut", hut(), BlockPos.ZERO);
			check(made.getSchematic().writeToFile(file.getParent(), "hut", false), "cannot write " + file);
		}
		SchematicPlacement placement = context.computeOnClient(mc -> SchematicPlacement.createFor(
			LitematicaSchematic.createFromFile(file.getParent(), "hut.litematic"), at(nextX, GROUND, 0), "hut", true, true));
		removePlacements();
		context.runOnClient(mc -> DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false));
		give(hut());
		start(placement, at(nextX + 1, GROUND, 2));
		finish("hut");
		compare(placement);
		context.runOnClient(mc -> {
			mc.player.setYRot(-35);
			mc.player.setXRot(-5);
		});
		teleport(at(nextX - 3, GROUND, -7));
		screenshot("hut");
	}

	private static Map<BlockPos, String> hut() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int x = 0; x < 6; x++) {
			for (int z = 0; z < 6; z++) {
				boolean edge = x == 0 || x == 5 || z == 0 || z == 5;
				blocks.put(at(x, 0, z), edge ? "cobblestone" : "oak_planks");
				for (int y = 1; y <= 3; y++) {
					if (edge && !(x == 2 && z == 0 && y < 3)) {
						blocks.put(at(x, y, z), y == 2 && (x == 3 || z == 3) ? "glass" : "oak_planks");
					}
				}
			}
		}
		blocks.put(at(2, 1, 0), "oak_door[facing=south,half=lower]");
		blocks.put(at(2, 2, 0), "oak_door[facing=south,half=upper]");
		for (int x = 0; x < 6; x++) {
			blocks.put(at(x, 4, 0), "oak_stairs[facing=south]");
			blocks.put(at(x, 4, 5), "oak_stairs[facing=north]");
		}
		blocks.put(at(4, 1, 4), "chest[facing=west]");
		blocks.put(at(1, 1, 4), "furnace[facing=east]");
		blocks.put(at(4, 1, 1), "torch");
		blocks.put(at(7, 0, 1), "piston[facing=up]");
		blocks.put(at(7, 0, 3), "observer[facing=south]");
		return blocks;
	}

	private void turnedPlacements() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		blocks.put(at(0, 0, 0), "oak_stairs[facing=east]");
		blocks.put(at(1, 0, 0), "stone");
		blocks.put(at(2, 0, 1), "furnace[facing=north]");
		blocks.put(at(3, 0, 1), "oak_log[axis=x]");
		for (Mirror mirror : Mirror.values()) {
			for (Rotation rotation : Rotation.values()) {
				SchematicPlacement placement = place("turned", blocks, at(nextX, GROUND, 0));
				context.runOnClient(mc -> {
					placement.setRotation(rotation, null);
					placement.setMirror(mirror, null);
				});
				check(cells(placement).size() == blocks.size(), "turned plan has " + cells(placement).size() + " blocks");
				// Litematica draws its own preview in the background, by its own code.
				for (Plan.Cell cell : cells(placement)) {
					waitFor(() -> context.computeOnClient(mc -> {
						boolean same = SchematicWorldHandler.getSchematicWorld().getBlockState(cell.pos) == cell.wanted;
						if (!same && mc.level.getGameTime() % 40 == 0) {
							// After a quick swap of placements, Litematica sometimes misses a chunk of its preview.
							DataManager.getSchematicPlacementManager().markChunkForRebuild(new ChunkPos(cell.pos));
						}
						return same;
					}), rotation + " " + mirror + ": Litematica shows " + cell.wanted + " at " + cell.pos.toShortString());
				}
				removePlacements();
			}
		}
		SchematicPlacement placement = place("turned", blocks, at(nextX, GROUND, 0));
		context.runOnClient(mc -> placement.setRotation(Rotation.CLOCKWISE_90, null));
		give(blocks);
		start(placement, at(nextX, GROUND, 0));
		finish("turned");
		compare(placement);
	}

	private void overlapAndOutside() {
		BlockPos corner = at(nextX, GROUND, 0);
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone");
		SchematicPlacement first = place("first", blocks, corner);
		SchematicPlacement second = place("second", blocks, corner.offset(2, 0, 2));
		give(blocks);
		teleport(corner.offset(-5, 0, 0));
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		context.waitTicks(5);
		check(status().startsWith("Paused: Stand inside an enabled schematic placement first | Retry in "), status());
		teleport(corner.offset(3, 0, 2));
		context.waitTicks(45);
		check(state() == State.OFF && status().equals("Auto Build failed: " + Builder.OVERLAP), status());
		screenshot("overlap");
		// Outside the shared part it is clear again which one is meant.
		context.runOnClient(mc -> second.toggleEnabled());
		start(first, corner.offset(3, 0, 2));
		finish("first");
		compare(first);
	}

	private void missingMaterials() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "glass", at(3, 0, 3), "glass");
		SchematicPlacement placement = place("missing", blocks, at(nextX, GROUND, 0));
		command("give @a stone 1");
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> status().contains("Missing 2 Glass"), "missing glass");
		check(state() == State.RUNNING, "it should wait, not stop");
		command("give @a glass 2");
		finish("missing");
		compare(placement);
	}

	private void pauseResumeCancel() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 25; i++) {
			blocks.put(at(i % 5, 0, i / 5), "oak_planks");
		}
		SchematicPlacement placement = place("pause", blocks, at(nextX, GROUND, 0));
		give(blocks);
		// Not in the hotbar, so it has to open the inventory.
		command("item replace entity @a hotbar.0 with air");
		command("item replace entity @a inventory.20 with oak_planks 64");
		context.runOnClient(mc -> AutoBuild.config().all.forEach(setting -> setting.reset()));
		start(placement, at(nextX + 2, GROUND, 2));
		draw(true);
		waitFor(() -> context.computeOnClient(mc -> mc.screen instanceof InventoryScreen), "inventory opens");
		waitFor(() -> blocks() >= 3, "first blocks");
		waitFor(() -> context.computeOnClient(mc -> mc.getPerTickGizmos().stream().anyMatch(gizmo -> gizmo.gizmo() instanceof CuboidGizmo box
			&& mc.level.getBlockState(BlockPos.containing(box.aabb().getCenter())).isAir()
			&& box.aabb().getCenter().subtract(mc.player.getEyePosition()).normalize().dot(mc.player.getViewVector(1)) > 0.9)), "the camera turns to the outline");
		screenshot("building");
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		context.waitTicks(15);
		check(state() == State.PAUSED, "H should pause");
		oneLineStatus();
		int before = placedOnServer(placement);
		context.waitTicks(40);
		check(placedOnServer(placement) == before, "it kept building while paused");
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		waitFor(() -> placedOnServer(placement) >= before + 2, "resume");
		context.getInput().holdKey(GLFW.GLFW_KEY_S);
		context.waitTicks(3);
		check(status().equals("Waiting for your input to stop"), "holding a key: " + status());
		context.getInput().releaseKey(GLFW.GLFW_KEY_S);
		context.getInput().pressKey(GLFW.GLFW_KEY_B);
		context.waitTicks(3);
		check(context.computeOnClient(mc -> mc.screen instanceof BuilderScreen), "B should open the menu");
		check(status().equals("Waiting for you to close the menu"), "open menu: " + status());
		screenshot("menu");
		context.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
		int then = placedOnServer(placement);
		waitFor(() -> placedOnServer(placement) >= then + 2, "goes on after the menu");
		context.runOnClient(mc -> AutoBuild.builder().cancel("Cancelled"));
		int end = placedOnServer(placement);
		context.waitTicks(30);
		check(state() == State.OFF && placedOnServer(placement) == end && end < 25, "cancel");
		check(fastest <= 25, "normal blocks turned the camera by " + fastest + " degrees in a tick");
		check(!context.computeOnClient(mc -> mc.options.keyShift.isDown() || mc.options.keyUp.isDown()), "keys stay pressed after a cancel");
	}

	/** With big text, in the bottom left corner. */
	private void oneLineStatus() {
		context.getInput().resizeWindow(1920, 1080);
		context.runOnClient(mc -> {
			mc.options.guiScale().set(4);
			mc.resizeDisplay();
		});
		context.waitTicks(2);
		context.takeScreenshot("status-line");
		context.getInput().resizeWindow(320, 240);
		draw(true);
	}

	private void refusedByServer() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "stone", at(3, 0, 3), "stone", at(0, 0, 3), "stone");
		SchematicPlacement placement = place("refused", blocks, at(nextX, GROUND, 0));
		give(blocks);
		refuse = true;
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> state() == State.PAUSED, "refused blocks pause the build");
		check(status().contains("server undid the last 3 blocks"), status());
		refuse = false;
		context.runOnClient(mc -> AutoBuild.builder().resume());
		finish("refused");
		compare(placement);
	}

	private void neverBreaks() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "oak_log[axis=x]", at(3, 3, 3), "stone", at(1, 0, 3), "water");
		BlockPos corner = at(nextX, GROUND, 0);
		SchematicPlacement placement = place("wrong", blocks, corner);
		give(blocks);
		// Not dirt: grass can grow over it.
		command("setblock " + text(corner) + " bricks");
		start(placement, corner.offset(1, 0, 1));
		waitFor(() -> state() != State.RUNNING, "stops");
		check(state() == State.PAUSED && status().contains("Stone at " + corner.offset(3, 3, 3).toShortString() + " has no block next to it to click on")
			&& status().contains("Different in the world: 1, first: Stone") && status().contains("Place by hand: 1 Water"), status());
		check(status().contains("Oak Log at " + corner.offset(3, 0, 0).toShortString() + " needs a block on its east or west side to click on"), status());
		check(onServer(corner).is(state("bricks").getBlock()), "the bricks are now " + onServer(corner));
	}

	private void printerDoesNotWalk() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(1, 0, 0), "chest[facing=south]", at(1, 1, 0), "stone", at(0, 0, 20), "stone");
		BlockPos corner = at(nextX, GROUND, 0);
		SchematicPlacement placement = place("printer", blocks, corner);
		give(blocks);
		context.runOnClient(mc -> {
			AutoBuild.config().mode.set(Config.Mode.PRINTER);
			AutoBuild.config().alwaysShift.set(false);
		});
		start(placement, corner.offset(1, 0, 2));
		waitFor(() -> status().equals("Nothing to place in reach. Move closer"), "printer builds what is in reach");
		check(placedOnServer(placement) == 3, "printer placed " + placedOnServer(placement));
		check(context.computeOnClient(mc -> mc.player.position().distanceTo(corner.offset(1, 0, 2).getBottomCenter())) < 0.01, "printer walked");
		teleport(corner.offset(1, 0, 19));
		finish("printer");
		compare(placement);
	}

	/** Pistons that only a few spots on a one block wide wall can turn the right way. Walking varies, so it runs several times. */
	private void narrowWall() {
		for (int run = 0; run < 4; run++) {
			fresh();
			Map<BlockPos, String> blocks = new LinkedHashMap<>();
			for (int x = 0; x < 6; x++) {
				for (int y = 0; y <= Math.min(3, x); y++) {
					blocks.put(at(x, y, 4), "stone");
				}
			}
			blocks.put(at(3, 2, 5), "stone");
			blocks.put(at(5, 2, 3), "stone");
			blocks.put(at(3, 2, 3), "stone");
			blocks.put(at(3, 3, 5), "piston[facing=north]");
			blocks.put(at(5, 3, 3), "dispenser[facing=north]");
			buildAll("edge " + run, blocks);
		}
	}

	private void menuRows() {
		context.getInput().resizeWindow(1280, 720);
		draw(true);
		context.getInput().pressKey(GLFW.GLFW_KEY_B);
		context.waitTicks(3);
		context.getInput().pressKey(GLFW.GLFW_KEY_TAB);
		for (int i = 0; i < 20 && !focused().startsWith("Aim speed"); i++) {
			context.getInput().pressKey(GLFW.GLFW_KEY_DOWN);
			context.waitTick();
		}
		check(focused().startsWith("Aim speed"), "the arrow keys do not get past a heading, but to " + focused());
		context.getInput().pressKey(GLFW.GLFW_KEY_DOWN);
		context.waitTicks(2);
		context.takeScreenshot("menu-keyboard");
		scroll(0);
		typesValues();
		scroll(0.8);
		context.getInput().setCursorPos(360, 400);
		context.waitTicks(2);
		context.takeScreenshot("menu-supplies");
		context.getInput().setCursorPos(5, 5);
		scroll(1);
		click("Support");
		context.getInput().typeChars("packed");
		context.waitTicks(3);
		click("Packed Ice");
		check(context.computeOnClient(mc -> AutoBuild.config().support.get() == Blocks.PACKED_ICE), "support is " + AutoBuild.config().support.text());
		click("Webhook");
		context.getInput().typeChars("http://example.org");
		context.waitTicks(3);
		context.takeScreenshot("menu-bad-webhook");
		check(AutoBuild.config().webhook.get().isEmpty(), "took a bad address");
		context.runOnClient(mc -> ((EditBox) widget("Webhook")).setValue("https://example.org/hook"));
		click("Debug");
		context.waitTicks(3);
		context.takeScreenshot("menu-support");
		context.getInput().resizeWindow(640, 480);
		draw(true);
		context.waitTicks(2);
		context.takeScreenshot("menu-small");
		check(AutoBuild.config().webhook.get().equals("https://example.org/hook") && AutoBuild.config().debug.get(), "webhook or debug not set");
		context.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
		context.waitTicks(2);
		Config saved = new Config(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("autobuild.json"));
		saved.load();
		check(saved.support.get() == Blocks.PACKED_ICE && saved.debug.get(), "the menu did not save");
		context.getInput().resizeWindow(320, 240);
	}

	private void typesValues() {
		check(!isListed("Hold aim (ms)") && !isListed("Buy limit"), "shows options of something that is off");
		context.takeScreenshot("menu-hold-off");
		context.runOnClient(mc -> {
			EditBox box = (EditBox) widget("Block count value");
			// The cursor goes to the first character in sight.
			box.onClick(new MouseButtonEvent(box.getX() + 4, box.getY() + 6, new MouseButtonInfo(0, 0)), false);
			check(box.getValue().equals("6400") && box.getCursorPosition() == 0, "Block count has " + box.getValue() + ", but shows it from character " + box.getCursorPosition());
		});
		click("Hold aim");
		check(isListed("Hold aim (ms)") && isListed("Hold aim (ms) value"), "Hold aim shows no slider and box");
		type("Hold aim (ms) value", "135");
		check(AutoBuild.config().holdAimTime.text().equals("135"), "typed 135, got " + AutoBuild.config().holdAimTime.text());
		type("Hold aim (ms) value", "5000");
		context.takeScreenshot("menu-hold-on");
		check(AutoBuild.config().holdAimTime.text().equals("135"), "5000 is too much, got " + AutoBuild.config().holdAimTime.text());
		context.getInput().pressKey(GLFW.GLFW_KEY_ENTER);
		context.waitTicks(2);
		check(context.computeOnClient(mc -> ((EditBox) widget("Hold aim (ms) value")).getValue()).equals("135"), "Enter does not show the value that counts");
		type("Hold aim (ms) value", "");
		context.getInput().pressKey(GLFW.GLFW_KEY_BACKSPACE);
		click("Hold aim (ms)");
		context.runOnClient(mc -> AutoBuild.config().holdAimTime.set(135, 135));
		type("Place delay (ticks) high", "33");
		type("Place delay (ticks) low", "11");
		type("Place delay (ticks) high", "50");
		check(AutoBuild.config().placeDelay.text().equals("11 - 33"), "place delay is " + AutoBuild.config().placeDelay.text());
		context.waitTicks(2);
		context.takeScreenshot("menu-typed");
		click("Take breaks");
		check(!isListed("Block count") && !isListed("Break (minutes)"), "still shows the break options");
		click("Take breaks");
		check(isListed("Block count"), "the break options do not come back");
		context.runOnClient(mc -> AutoBuild.config().supplies.set(Config.Supplies.DONUT));
		context.waitTicks(3);
		check(isListed("Buy limit") && isListed("Use orders") && !isListed("Home slot"), "wrong options for DonutSMP");
	}

	private void type(String box, String text) {
		click(box);
		context.getInput().typeChars(text);
		context.waitTicks(2);
	}

	private boolean isListed(String name) {
		return context.computeOnClient(mc -> ((ContainerEventHandler) mc.screen.children().getFirst()).children().stream()
			.flatMap(row -> ((ContainerEventHandler) row).children().stream()).anyMatch(widget -> ((AbstractWidget) widget).getMessage().getString().equals(name)));
	}

	/** The view stays for the set time after a piston when a normal block comes next, and only then. */
	private void holdsTheView() {
		int off = ticksUntilTurn("stone", false, 1000);
		int zero = ticksUntilTurn("stone", true, 0);
		int half = ticksUntilTurn("stone", true, 500);
		int full = ticksUntilTurn("stone", true, 1000);
		int facing = ticksUntilTurn("oak_log[axis=y]", true, 1000);
		System.out.println("CHECKED hold aim, ticks until the camera turns: off " + off + ", 0 ms " + zero + ", 500 ms " + half + ", 1000 ms " + full + ", next block has a direction " + facing);
		check(off < 8 && zero < 8, "waits although hold aim is off or 0");
		check(half >= 10 && half < 18 && full >= 20 && full < 28, "does not hold for the set time");
		check(facing < 18, "holds before another block with a direction");
	}

	private int ticksUntilTurn(String second, boolean hold, int ms) {
		fresh();
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		blocks.put(at(0, 0, 0), "piston[facing=up]");
		blocks.put(at(0, 1, 0), second);
		// Only makes the box bigger, so there is room to stand in it.
		blocks.put(at(3, 0, 3), "air");
		SchematicPlacement placement = place("hold " + second + " " + hold + " " + ms, blocks, at(nextX, GROUND, 0));
		give(blocks);
		context.runOnClient(mc -> {
			AutoBuild.config().holdAim.set(hold);
			AutoBuild.config().holdAimTime.set(ms, ms);
		});
		BlockPos piston = at(nextX, GROUND, 0);
		viewTicks = -1;
		viewBlock = piston;
		start(placement, piston.offset(2, 0, 2));
		finish(placement.getName());
		viewBlock = null;
		compare(placement);
		return viewTicks;
	}

	/** Counts the ticks from the first block until the camera leaves it. */
	private void watchView(Minecraft mc) {
		if (viewBlock == null || mc.level == null || mc.level.getBlockState(viewBlock).isAir()) {
			return;
		}
		if (viewTicks < 0) {
			viewTicks = 0;
			viewYaw = mc.player.getYRot();
			viewPitch = mc.player.getXRot();
		} else if (Math.hypot(Mth.wrapDegrees(mc.player.getYRot() - viewYaw), mc.player.getXRot() - viewPitch) < 4) {
			viewTicks++;
		} else {
			viewBlock = null;
		}
	}

	private void scroll(double part) {
		context.runOnClient(mc -> {
			AbstractScrollArea rows = (AbstractScrollArea) mc.screen.children().getFirst();
			rows.setScrollAmount(rows.maxScrollAmount() * part);
		});
		context.waitTicks(3);
	}

	private String focused() {
		return context.computeOnClient(mc -> {
			GuiEventListener focused = mc.screen;
			while (focused instanceof ContainerEventHandler container && container.getFocused() != null) {
				focused = container.getFocused();
			}
			return focused instanceof AbstractWidget widget ? widget.getMessage().getString() : "nothing";
		});
	}

	/** The option or button with this name in the settings list. */
	private static AbstractWidget widget(String name) {
		ContainerEventHandler rows = (ContainerEventHandler) Minecraft.getInstance().screen.children().getFirst();
		return rows.children().stream().flatMap(row -> ((ContainerEventHandler) row).children().stream()).map(AbstractWidget.class::cast)
			.filter(widget -> widget.visible && widget.getMessage().getString().equals(name)).findFirst().orElseThrow(() -> new AssertionError("no " + name));
	}

	private void click(String name) {
		context.runOnClient(mc -> {
			AbstractScrollArea rows = (AbstractScrollArea) mc.screen.children().getFirst();
			rows.setScrollAmount(rows.scrollAmount() + widget(name).getY() - rows.getY() - rows.getHeight() / 2.0);
		});
		context.waitTicks(2);
		context.runOnClient(mc -> {
			AbstractWidget widget = widget(name);
			MouseButtonEvent event = new MouseButtonEvent(widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0, new MouseButtonInfo(0, 0));
			check(mc.screen.mouseClicked(event, false), "nothing to click at " + name);
			mc.screen.mouseReleased(event);
		});
		context.waitTicks(2);
	}

	private void eatsAndBuysFood() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "stone", at(3, 0, 3), "stone");
		for (Config.Food food : List.of(Config.Food.STEAK, Config.Food.GOLDEN_CARROT)) {
			fresh();
			String search = food == Config.Food.STEAK ? "steak stack" : "golden carrot stack";
			FakeMarket.LISTINGS.put(search, List.of(FakeMarket.stack(food.item, 64, "$ 31.2K"), FakeMarket.stack(food.item, 64, "$ 30K")));
			SchematicPlacement placement = place(search, blocks, at(nextX, GROUND, 0));
			give(blocks);
			context.runOnClient(mc -> AutoBuild.config().autoEat.set(food));
			hunger(10);
			start(placement, at(nextX + 1, GROUND, 1));
			finish(search);
			compare(placement);
			check(FakeMarket.LOG.equals(List.of("/ah " + search, "listing 0", "confirm", "closed Auction (Page 1)")), "bought like this: " + FakeMarket.LOG);
			int left = context.computeOnClient(mc -> mc.player.getInventory().countItem(food.item));
			int full = server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().getFoodData().getFoodLevel());
			check(left == 63 && full >= 16, search + ": " + left + " left, food level " + full);
			check(!context.computeOnClient(mc -> mc.options.keyUse.isDown()), "the use key stays pressed");
		}
	}

	private void ordersThenAuction() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 12; i++) {
			blocks.put(at(i % 4, 0, i / 4 * 2), i < 8 ? "glass" : "oak_planks");
		}
		// Glass is not in the list, so it has to close the list and the page behind it before /ah.
		FakeMarket.ORDERED.add(new ItemStack(Items.OAK_PLANKS, 32));
		FakeMarket.LISTINGS.put("glass stack", List.of(FakeMarket.stack(Items.GLASS, 16, "$ 900K"), FakeMarket.stack(Items.GLASS, 16, "$ 22 each"),
			FakeMarket.stack(Items.GLASS, 16, "$ 1.1K"), FakeMarket.stack(Items.GLASS, 16, "$ 1K")));
		SchematicPlacement placement = place("market", blocks, at(nextX, GROUND, 0));
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().debug.set(true);
		});
		start(placement, at(nextX + 1, GROUND, 1));
		finish("market");
		compare(placement);
		check(FakeMarket.LOG.equals(List.of("/order", "closed Orders -> Your Orders", "closed Orders (Page 1)", "/ah glass stack", "listing 2", "confirm",
			"/order", "collect", "closed Orders -> Collect Items")), "it went like this: " + FakeMarket.LOG);
	}

	private void careful() {
		// Nobody sells a whole stack, so it has to ask again without "stack".
		FakeMarket.LISTINGS.put("glass", List.of(FakeMarket.stack(Items.GLASS, 16, "$ 1.1K")));
		SchematicPlacement placement = place("careful", Map.of(at(0, 0, 0), "glass", at(3, 0, 3), "glass"), at(nextX, GROUND, 0));
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useOrders.set(false);
		});
		Runnable again = () -> context.runOnClient(mc -> {
			AutoBuild.builder().toggle();
			AutoBuild.builder().toggle();
		});
		FakeMarket.confirmShows = FakeMarket.stack(Items.GLASS, 16, "$ 1.2K");
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> status().contains("the price went up"), "price went up");
		check(!FakeMarket.LOG.contains("confirm") && title().isEmpty(), "went on: " + FakeMarket.LOG);
		FakeMarket.confirmShows = FakeMarket.stack(Items.DIRT, 16, "$ 1.1K");
		again.run();
		waitFor(() -> status().contains("the confirm page shows another item"), "another item");
		check(!FakeMarket.LOG.contains("confirm") && title().isEmpty(), "went on: " + FakeMarket.LOG);
		FakeMarket.confirmShows = null;
		FakeMarket.delivers = false;
		again.run();
		waitFor(() -> status().contains("the item did not arrive"), "item does not arrive");
		context.waitTicks(700);
		check(FakeMarket.LOG.stream().filter("confirm"::equals).count() == 1, "paid again: " + FakeMarket.LOG);
		FakeMarket.delivers = true;
		for (int slot = 0; slot < 36; slot++) {
			command("item replace entity @a container." + slot + " with dirt 64");
		}
		context.waitTicks(5);
		again.run();
		waitFor(() -> status().contains("Your inventory is full"), "full inventory");
		command("clear @a");
		context.waitTicks(5);
		again.run();
		finish("careful");
		compare(placement);
	}

	/** The server opens the Orders page again after its list was closed, and only then may the build go on. */
	private void closesMenusBeforeBuilding() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone");
		SchematicPlacement placement = place("leftover", blocks, at(nextX, GROUND, 0));
		command("give @a stone 1");
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> status().contains("Missing 1 Stone"), "leftover is half done");
		context.runOnClient(mc -> AutoBuild.builder().toggle());
		context.runOnClient(mc -> mc.player.connection.sendCommand("order"));
		waitFor(() -> title().equals("Orders (Page 1)"), "orders open");
		context.runOnClient(mc -> mc.gameMode.handleInventoryMouseClick(mc.player.containerMenu.containerId, 51, 0, ClickType.PICKUP, mc.player));
		waitFor(() -> title().equals("Orders -> Your Orders"), "list opens");
		command("give @a stone 1");
		context.runOnClient(mc -> AutoBuild.builder().toggle());
		finish("leftover");
		compare(placement);
		context.waitTicks(20);
		check(title().isEmpty(), "still open: " + title());
		check(FakeMarket.LOG.equals(List.of("/order", "closed Orders -> Your Orders", "closed Orders (Page 1)")), "closed like this: " + FakeMarket.LOG);
	}

	private void cheaperColor() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "gray_concrete", at(3, 0, 3), "gray_concrete");
		FakeMarket.LISTINGS.put("gray concrete stack", List.of(FakeMarket.stack(Items.GRAY_CONCRETE, 64, "$ 5M")));
		FakeMarket.LISTINGS.put("concrete stack", List.of(FakeMarket.stack(Items.GRAY_CONCRETE, 64, "$ 5M"), FakeMarket.stack(Items.STONE, 64, "$ 1"),
			FakeMarket.stack(Items.LIME_CONCRETE, 64, "$ 20K")));
		SchematicPlacement placement = place("family", blocks, at(nextX, GROUND, 0));
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.HUGO);
			AutoBuild.config().useOrders.set(false);
		});
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> status().contains("every listing is above your buy limit"), "too expensive");
		check(FakeMarket.LOG.equals(List.of("/ah gray concrete stack", "closed Auction (Page 1)")), "went like this: " + FakeMarket.LOG);
		context.runOnClient(mc -> {
			AutoBuild.config().blockFamily.set(true);
			AutoBuild.builder().toggle();
			AutoBuild.builder().toggle();
		});
		finish("family");
		check(onServer(at(nextX, GROUND, 0)).is(state("lime_concrete").getBlock()) && onServer(at(nextX + 3, GROUND, 3)).is(state("lime_concrete").getBlock()), "not lime concrete");
	}

	private void giveCommands() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "bricks", at(3, 0, 3), "bricks");
		SchematicPlacement placement = place("give", blocks, at(nextX, GROUND, 0));
		server.runOnServer(s -> s.getPlayerList().op(s.getPlayerList().getPlayers().getFirst().nameAndId()));
		context.runOnClient(mc -> AutoBuild.config().supplies.set(Config.Supplies.GIVE));
		start(placement, at(nextX + 1, GROUND, 1));
		finish("give");
		compare(placement);
		check(FakeMarket.LOG.isEmpty(), "used " + FakeMarket.LOG);
		check(count("bricks") == 62, "it did not ask for a whole stack: " + count("bricks") + " left");
	}

	private void homes() {
		// On a platform, so there is somewhere to fall down from.
		command("fill " + (nextX - 4) + " " + (GROUND + 5) + " -4 " + (nextX + 8) + " " + (GROUND + 5) + " 8 smooth_stone");
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int y = 0; y < 2; y++) {
			blocks.put(at(0, y, 0), "stone");
			blocks.put(at(4, y, 4), y == 1 ? "glass" : "stone");
		}
		BlockPos corner = at(nextX, GROUND + 6, 0);
		SchematicPlacement placement = place("homes", blocks, corner);
		command("give @a stone 3");
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useHome.set(true);
			AutoBuild.config().useBackup.set(true);
			AutoBuild.config().backupSlot.set(3, 3);
		});
		start(placement, corner.offset(2, 0, 2));
		waitFor(() -> status().contains("Missing 1 Glass"), "homes needs glass");
		check(FakeMarket.LOG.subList(0, 4).equals(List.of("/delhome 1", "/sethome 1", "/delhome 3", "/sethome 3")), "saved like this: " + FakeMarket.LOG);
		FakeMarket.LOG.clear();
		teleport(corner.offset(2, -6, 12));
		waitFor(() -> FakeMarket.LOG.contains("/home 1"), "falls and goes home");
		waitFor(() -> context.computeOnClient(mc -> mc.player.getY() > corner.getY() - 0.1), "is back up");
		FakeMarket.LOG.clear();
		FakeMarket.mainHomeWorks = false;
		teleport(corner.offset(2, -6, 12));
		waitFor(() -> FakeMarket.LOG.contains("/home 3"), "uses the backup home");
		check(FakeMarket.LOG.getFirst().equals("/home 1"), "main home first: " + FakeMarket.LOG);
		waitFor(() -> context.computeOnClient(mc -> mc.player.getY() > corner.getY() - 0.1), "is back up again");
		command("give @a glass 1");
		finish("homes");
		compare(placement);
	}

	private void supports() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(4, 3, 4), "gold_block");
		BlockPos corner = at(nextX, GROUND, 0);
		SchematicPlacement placement = place("support", blocks, corner);
		give(blocks);
		command("give @a packed_ice 8");
		context.runOnClient(mc -> AutoBuild.config().support.set(Blocks.PACKED_ICE));
		start(placement, corner.offset(1, 0, 1));
		finish("support");
		compare(placement);
		for (int y = 0; y < 3; y++) {
			check(onServer(corner.offset(4, y, 4)).is(Blocks.PACKED_ICE), "no support at height " + y);
		}
		check(status().contains("Supports to remove: 3"), status());
	}

	/** One column for four connected blocks and one block below sand. One more is fine when the player stepped off the column too early. */
	private void fewSupports() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		blocks.put(at(0, 0, 0), "stone");
		for (int i = 0; i < 4; i++) {
			blocks.put(at(4 + i, 3, 4), "gold_block");
		}
		blocks.put(at(7, 2, 4), "gold_block");
		blocks.put(at(2, 1, 7), "sand");
		BlockPos corner = at(nextX, GROUND, 0);
		SchematicPlacement placement = place("floating", blocks, corner);
		give(blocks);
		command("give @a packed_ice 8");
		context.runOnClient(mc -> AutoBuild.config().support.set(Blocks.PACKED_ICE));
		start(placement, corner.offset(1, 0, 1));
		finish("floating");
		compare(placement);
		// Three are enough. A climb that fails costs one more, and a column below every block would be twelve.
		check(status().matches(".*Supports to remove: [3-5]"), status());
		check(onServer(corner.offset(7, 0, 4)).is(Blocks.PACKED_ICE) && onServer(corner.offset(2, 0, 7)).is(Blocks.PACKED_ICE), "supports in the wrong place");
	}

	/** Thin and high, too far apart to jump from one to the next. */
	private void pillars() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int y = 0; y < 5; y++) {
			blocks.put(at(0, y, 0), "stone");
			blocks.put(at(7, y, 0), "stone");
			blocks.put(at(3, y, 7), "stone");
		}
		SchematicPlacement placement = place("pillars", blocks, at(nextX, GROUND, 0));
		give(blocks);
		command("give @a packed_ice 64");
		context.runOnClient(mc -> AutoBuild.config().support.set(Blocks.PACKED_ICE));
		start(placement, at(nextX + 2, GROUND, 2));
		finish("pillars");
		compare(placement);
		check(count("packed_ice") >= 64 - 4, "used " + (64 - count("packed_ice")) + " blocks to climb");
	}

	private void startsWhereThePlayerStands() {
		BlockPos corner = at(nextX, GROUND, 0);
		command("fill " + text(corner.offset(1, 1, 0)) + " " + text(corner.offset(3, 1, 3)) + " smooth_stone");
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int y = 0; y < 4; y++) {
			blocks.put(at(0, y, 0), "stone");
		}
		blocks.put(at(3, 3, 3), "air");
		SchematicPlacement placement = place("layer", blocks, corner);
		give(blocks);
		start(placement, corner.offset(2, 2, 2));
		context.waitTicks(3);
		int first = context.computeOnClient(mc -> AutoBuild.builder().plan().firstLayer);
		check(first == 2, "starts on layer " + first);
		finish("layer");
		check(onServer(corner).isAir(), "it built the layer below");
		for (int y = 1; y < 4; y++) {
			check(onServer(corner.above(y)).is(Blocks.STONE), "layer " + (y + 1) + " is missing");
		}
	}

	/** H starts from the layer below the feet every time, not from the lowest one that is open. */
	private void resumesWhereThePlayerStands() {
		BlockPos corner = at(nextX, GROUND, 0);
		command("fill " + text(corner.offset(1, 2, 0)) + " " + text(corner.offset(3, 2, 3)) + " smooth_stone");
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int y = 0; y < 5; y++) {
			blocks.put(at(0, y, 0), "stone");
		}
		blocks.put(at(3, 4, 3), "air");
		// Nothing to build with, so it waits.
		start(place("resume", blocks, corner), corner.offset(2, 3, 2));
		for (int feet : new int[] {3, 0, 3}) {
			if (state() == State.RUNNING) {
				context.waitTicks(3);
				context.getInput().pressKey(GLFW.GLFW_KEY_H);
				context.waitTicks(2);
				check(state() == State.PAUSED, "H should pause, but it is " + state());
			}
			teleport(corner.offset(2, feet, 2));
			// In the middle of a jump, on the way up through the next layer.
			context.getInput().holdKey(GLFW.GLFW_KEY_SPACE);
			context.waitTicks(feet == 0 ? 2 : 5);
			double height = context.computeOnClient(mc -> mc.player.getY()) - GROUND - feet;
			context.getInput().pressKey(GLFW.GLFW_KEY_H);
			context.waitTicks(2);
			context.getInput().releaseKey(GLFW.GLFW_KEY_SPACE);
			int first = context.computeOnClient(mc -> AutoBuild.builder().plan().firstLayer);
			check(height > (feet == 0 ? 0 : 1) && first == Math.max(1, feet), "standing at " + feet + ", " + height + " up in a jump, it starts on layer " + first);
		}
		give(blocks);
		finish("resume");
		for (int y = 0; y < 5; y++) {
			check(onServer(corner.above(y)).isAir() == y < 2, "layer " + (y + 1) + " is " + onServer(corner.above(y)));
		}
	}

	/** With the slowest camera, it still looks at each turned block at once. For others it turns slowly. */
	private void flicksToTurnedBlocks() {
		for (String name : List.of("piston", "stone", "piston without flick")) {
			String block = name.split(" ")[0];
			boolean flicks = name.equals("piston");
			fresh();
			context.runOnClient(mc -> {
				AutoBuild.config().easyPlace.set(true);
				AutoBuild.config().flick.set(!name.endsWith("without flick"));
				AutoBuild.config().aimSpeed.set(4, 4);
			});
			String[] sides = {"down", "north", "up", "west", "down", "south", "up", "east"};
			Map<BlockPos, String> blocks = new LinkedHashMap<>();
			for (int i = 0; i < 9; i++) {
				if (i != 4) {
					blocks.put(at(i % 3 * 2, 0, i / 3 * 2), block.equals("stone") ? block : block + "[facing=" + sides[i > 4 ? i - 1 : i] + "]");
				}
			}
			SchematicPlacement placement = place("flick " + name, blocks, at(nextX, GROUND, 0));
			give(blocks);
			start(placement, at(nextX + 2, GROUND, 2));
			int ticks = 0;
			int blank = 0;
			int before = moves;
			while (state() == State.RUNNING && ticks < 2000) {
				blank += blocks() > 0 && blocks() < 7 && drawn().count() == 0 ? 1 : 0;
				context.waitTick();
				ticks++;
			}
			compare(placement);
			System.out.println("CHECKED flick: 8 " + name + " in " + ticks + " ticks, " + (moves - before) + " of them with a turn, fastest " + fastest
				+ " degrees in a tick, no outline in " + blank);
			check(blank == 0, "the outline blinks: " + blank + " ticks without it");
			check(flicks ? moves - before <= 8 && ticks < 8 * 16 : fastest <= 5, name + " took " + ticks + " ticks, fastest turn " + fastest);
		}
	}

	/** Food and blocks come from /give when that is picked, and always in a world that has no /ah. */
	private void giveInsteadOfAuctions() {
		server.runOnServer(s -> s.getPlayerList().op(s.getPlayerList().getPlayers().getFirst().nameAndId()));
		for (Config.Supplies supplies : List.of(Config.Supplies.GIVE, Config.Supplies.OFF, Config.Supplies.DONUT)) {
			fresh();
			boolean buys = supplies == Config.Supplies.DONUT;
			openMarket(supplies == Config.Supplies.GIVE);
			Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "bricks", at(3, 0, 3), "bricks");
			SchematicPlacement placement = place("steak " + supplies, blocks, at(nextX, GROUND, 0));
			if (supplies == Config.Supplies.OFF) {
				give(blocks);
			}
			context.runOnClient(mc -> {
				AutoBuild.config().supplies.set(supplies);
				AutoBuild.config().autoEat.set(Config.Food.STEAK);
				AutoBuild.config().sell.set(true);
				AutoBuild.config().useHome.set(buys);
			});
			hunger(10);
			start(placement, at(nextX + 1, GROUND, 1));
			finish("steak " + supplies);
			compare(placement);
			List<String> wanted = supplies == Config.Supplies.OFF ? List.of("give @s minecraft:cooked_beef 64")
				: List.of("give @s minecraft:cooked_beef 64", "give @s minecraft:bricks 64");
			check(sent.equals(wanted) && FakeMarket.LOG.isEmpty(), supplies + " sent " + sent);
			check(count("cooked_beef") == 63, supplies + ": " + count("cooked_beef") + " steaks left");
		}
		openMarket(true);
	}

	private void openMarket(boolean open) {
		FakeMarket.open = open;
		server.runOnServer(s -> s.getPlayerList().sendPlayerPermissionLevel(s.getPlayerList().getPlayers().getFirst()));
		context.waitTicks(5);
	}

	/** The next block shows through a wall, with a line to it and the way around the wall. */
	private void outlinesTheNextBlock() {
		BlockPos corner = at(nextX, GROUND, 0);
		command("fill " + text(corner.offset(0, 0, 5)) + " " + text(corner.offset(6, 3, 5)) + " smooth_stone");
		Map<BlockPos, String> blocks = Map.of(at(3, 0, 11), "piston[facing=down]", at(0, 0, 0), "air");
		SchematicPlacement placement = place("outline", blocks, corner);
		give(blocks);
		context.runOnClient(mc -> {
			AutoBuild.config().easyPlace.set(true);
			AutoBuild.config().sprint.set(false);
			mc.player.setYRot(5);
			mc.player.setXRot(20);
		});
		start(placement, corner.offset(3, 0, 1));
		waitFor(() -> status().equals("Walking to the next block"), "outline walks");
		context.waitTicks(2);
		AABB next = new AABB(corner.offset(3, 0, 11)).inflate(0.01);
		check(drawn().filter(gizmo -> gizmo.gizmo() instanceof CuboidGizmo box && box.aabb().equals(next)).count() == 1, "the next block has no outline through walls");
		check(drawn().filter(gizmo -> gizmo.gizmo() instanceof LineGizmo line && line.end().equals(next.getCenter())).count() == 1, "there is no line to the next block");
		check(drawn().filter(gizmo -> gizmo.gizmo() instanceof LineGizmo).count() > 2, "the way is not drawn");
		screenshot("outline");
		context.runOnClient(mc -> AutoBuild.config().showNext.set(false));
		context.waitTicks(2);
		check(state() == State.RUNNING && drawn().count() == 0, "it still draws when switched off");
		finish("outline");
		compare(placement);
		check(drawn().count() == 0, "it still draws after the build");
	}

	/** Each player's part of the layer, next block and line have one color. Alone, it is white again. */
	private void teamColors() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 81; i++) {
			blocks.put(at(i % 9, 0, i / 9), "stone");
		}
		BlockPos corner = at(nextX, GROUND, 0);
		// The mod's font has no Cyrillic letters, so these come from the game.
		SchematicPlacement placement = place("team \u0414\u043E\u043C", blocks, corner);
		give(blocks);
		List<RemotePlayer> mates = context.computeOnClient(mc -> {
			AutoBuild.config().teamwork.set(true);
			List<RemotePlayer> made = new ArrayList<>();
			for (String name : List.of("Alex", "Somebody_Else_16")) {
				RemotePlayer mate = new RemotePlayer(mc.level, new GameProfile(new UUID(made.size() == 0 ? Long.MIN_VALUE : Long.MAX_VALUE, 1), name));
				mate.setId(-100 - made.size());
				mate.snapTo(corner.getX() + (made.isEmpty() ? 0.5 : 8.5), GROUND + 1, 7.5, 180, 0);
				mc.level.addEntity(mate);
				made.add(mate);
			}
			mc.player.setXRot(35);
			return made;
		});
		start(placement, corner.offset(4, 0, 1));
		waitFor(() -> blocks() >= 3, "team builds");
		context.runOnClient(mc -> {
			List<SimpleGizmoCollector.GizmoInstance> all = List.copyOf(mc.getPerTickGizmos());
			Map<Vec3, Integer> parts = new HashMap<>();
			all.stream().filter(gizmo -> !gizmo.isAlwaysOnTop() && gizmo.gizmo() instanceof CuboidGizmo).map(gizmo -> (CuboidGizmo) gizmo.gizmo())
				.forEach(box -> parts.put(box.aabb().getCenter(), box.style().stroke() & 0xFFFFFF));
			check(Math.abs(parts.size() - AutoBuild.builder().plan().left()) <= 1 && Set.copyOf(parts.values()).size() == 3, parts.size() + " blocks marked in " + Set.copyOf(parts.values()));
			Set<Integer> seen = new HashSet<>();
			for (Player player : List.of(mc.player, mates.get(0), mates.get(1))) {
				LineGizmo line = all.stream().filter(gizmo -> gizmo.isAlwaysOnTop() && gizmo.gizmo() instanceof LineGizmo to && parts.containsKey(to.end())
					&& to.start().distanceTo(player.position()) < 0.5).map(gizmo -> (LineGizmo) gizmo.gizmo()).findFirst().orElseThrow(() -> new AssertionError("no line from " + player));
				int color = line.color() & 0xFFFFFF;
				check(seen.add(color) && parts.get(line.end()) == color, player + " has a line in " + color + " to a block in " + parts.get(line.end()));
				check(all.stream().anyMatch(gizmo -> gizmo.isAlwaysOnTop() && gizmo.gizmo() instanceof CuboidGizmo box && box.aabb().getCenter().equals(line.end())
					&& (box.style().stroke() & 0xFFFFFF) == color), player + " has no outline in their color");
			}
		});
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		screenshot("team");
		context.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		context.runOnClient(mc -> mates.forEach(mate -> mc.level.removeEntity(mate.getId(), Entity.RemovalReason.DISCARDED)));
		waitFor(() -> drawn().anyMatch(gizmo -> gizmo.gizmo() instanceof CuboidGizmo box && box.style().stroke() == 0xFFFFFFFF), "white when alone");
		finish("team");
		compare(placement);
	}

	/** What the mod drew in the last tick, seen through walls. */
	private Stream<SimpleGizmoCollector.GizmoInstance> drawn() {
		return context.computeOnClient(mc -> mc.getPerTickGizmos().stream().filter(SimpleGizmoCollector.GizmoInstance::isAlwaysOnTop).toList()).stream();
	}

	/** One press of the use key for each block, all from one spot, looking down at the ground. The camera never moves. */
	private void easyPlace() {
		useKey(true);
		for (Direction side : Direction.values()) {
			for (String block : List.of("piston", "observer", "dispenser")) {
				easy(block + "[facing=" + side.getName() + "]");
			}
		}
		for (Direction side : Direction.Plane.HORIZONTAL) {
			easy("oak_stairs[facing=" + side.getName() + "]");
			// These need more clicks once they stand.
			easy("repeater[facing=" + side.getName() + ",delay=3]");
			easy("oak_fence_gate[facing=" + side.getName() + ",open=true]");
		}
		for (String wanted : List.of("stone", "crafter[orientation=down_west]", "oak_sign[rotation=6]", "white_banner[rotation=11]", "furnace[facing=east]", "chest[facing=south]",
			"comparator[facing=north,mode=subtract]", "oak_trapdoor[facing=north,open=true]", "note_block[note=4]", "lever[face=floor,facing=north,powered=true]",
			"oak_log", "water")) {
			easy(wanted);
		}
		// Hoppers do not turn with the player, so the click decides.
		easy("hopper[facing=north]", "hopper[facing=down]", "");
		// A click on the ground cannot give these.
		easy("oak_slab[type=top]", "air", "does not fit");
		easy("end_rod[facing=west]", "air", "does not fit");
		easy("ladder[facing=west]", "air", "does not fit");
		useKey(false);
	}

	private void easy(String wanted) {
		easy(wanted, wanted, "");
	}

	private void easy(String wanted, String expected, String hint) {
		BlockPos target = prepare(Map.of(at(1, 0, 1), wanted), at(3, 0, 1)).getFirst();
		// The player turns around and presses at once, before the server knows the new view.
		context.runOnClient(mc -> mc.player.setYRot(Clicks.yaw(mc.player.getEyePosition().subtract(Vec3.atBottomCenterOf(target)))));
		context.waitTicks(3);
		lookAt(Vec3.atBottomCenterOf(target));
		press();
		if (!expected.equals("air")) {
			waitFor(() -> onServer(target).equals(state(expected)), "easy place of " + wanted + ", now " + onServer(target));
		}
		context.waitTicks(20);
		checkEasy(wanted, List.of(target), List.of(expected));
		check(overlay().contains(hint), wanted + " says " + overlay());
	}

	/** What a click may do besides placing one block. */
	private void easyPlaceClicks() {
		useKey(true);
		// Nothing in the schematic there: refused, except when crouching.
		BlockPos target = prepare(Map.of(at(1, 0, 1), "stone"), at(3, 0, 1)).getFirst();
		BlockPos beside = target.south();
		lookAt(Vec3.atBottomCenterOf(beside));
		press();
		context.waitTicks(10);
		check(onServer(beside).isAir() && overlay().contains("nothing to place"), "extra block: " + onServer(beside) + ", " + overlay());
		context.getInput().holdKey(GLFW.GLFW_KEY_LEFT_SHIFT);
		context.waitTicks(5);
		press();
		context.waitTicks(10);
		context.getInput().releaseKey(GLFW.GLFW_KEY_LEFT_SHIFT);
		check(onServer(beside).is(BlockTags.DIRT), "crouching gave " + onServer(beside));

		// Food is eaten, not swapped for a block. Without the item, nothing happens.
		target = prepare(Map.of(at(1, 0, 1), "stone"), at(3, 0, 1)).getFirst();
		command("item replace entity @a hotbar.0 with golden_apple");
		context.waitTicks(3);
		lookAt(Vec3.atBottomCenterOf(target));
		press();
		context.waitTicks(10);
		check(onServer(target).isAir(), "food placed " + onServer(target));
		command("clear @a");
		context.waitTicks(3);
		press();
		context.waitTicks(10);
		check(onServer(target).isAir() && overlay().contains("You have no Stone"), "no item: " + onServer(target) + ", " + overlay());

		// Off: the game places what is in the hand.
		target = prepare(Map.of(at(1, 0, 1), "piston[facing=down]"), at(3, 0, 1)).getFirst();
		// The switch in the menu, as the player uses it.
		easyPlaceInMenu(false);
		lookAt(Vec3.atBottomCenterOf(target));
		press();
		context.waitTicks(10);
		check(onServer(target).is(BlockTags.DIRT), "off: " + onServer(target));
		easyPlaceInMenu(true);

		// Against a chest it crouches. With nothing to place there, the chest opens.
		List<BlockPos> both = prepare(blocks(at(1, 0, 1), "chest[facing=east]", at(1, 1, 1), "observer[facing=down]"), at(3, 0, 1));
		command("setblock " + text(both.get(0)) + " chest[facing=east]");
		context.waitTicks(3);
		lookAt(Vec3.atBottomCenterOf(both.get(0)).add(0, 0.875, 0));
		press();
		context.waitTicks(20);
		checkEasy("observer on a chest", both, List.of("chest[facing=east]", "observer[facing=down]"));
		check(!context.computeOnClient(mc -> mc.player.isShiftKeyDown()), "still crouches");
		lookAt(Vec3.atBottomCenterOf(both.get(0)).add(0.4375, 0.4, 0));
		press();
		context.waitForScreen(ContainerScreen.class);
		context.setScreen(() -> null);

		// Another click does not change a repeater that is right.
		target = prepare(Map.of(at(1, 0, 1), "repeater[facing=north,delay=2]"), at(3, 0, 1)).getFirst();
		lookAt(Vec3.atBottomCenterOf(target));
		for (int i = 0; i < 6; i++) {
			press();
			context.waitTicks(7);
		}
		checkEasy("clicked repeater", List.of(target), List.of("repeater[facing=north,delay=2]"));

		// A repeater that already stands is set by the game's own clicks.
		target = prepare(Map.of(at(1, 0, 1), "repeater[facing=north,delay=4]"), at(3, 0, 1)).getFirst();
		command("setblock " + text(target) + " repeater[facing=north]");
		context.waitTicks(3);
		lookAt(Vec3.atBottomCenterOf(target));
		for (int i = 0; i < 5; i++) {
			press();
			context.waitTicks(7);
		}
		checkEasy("standing repeater", List.of(target), List.of("repeater[facing=north,delay=4]"));

		// The second click brings the water, from the inventory.
		String stairs = "oak_stairs[facing=south,waterlogged=true]";
		target = prepare(Map.of(at(1, 0, 1), stairs), at(3, 0, 1)).getFirst();
		command("item replace entity @a inventory.5 with water_bucket");
		context.waitTicks(3);
		lookAt(Vec3.atBottomCenterOf(target));
		press();
		context.waitTicks(20);
		press();
		context.waitTicks(40);
		checkEasy(stairs, List.of(target), List.of(stairs));

		// The slots of a crafter are closed when it opens.
		target = prepare(Map.of(at(1, 0, 1), "crafter[orientation=up_east]"), at(3, 0, 1)).getFirst();
		BlockPos crafter = target;
		context.runOnClient(mc -> ((CrafterBlockEntity) SchematicWorldHandler.getSchematicWorld().getBlockEntity(crafter)).setSlotState(4, false));
		lookAt(Vec3.atBottomCenterOf(target));
		press();
		context.waitTicks(20);
		press();
		context.waitForScreen(CrafterScreen.class);
		context.waitTicks(10);
		context.setScreen(() -> null);
		check(server.computeOnServer(s -> s.overworld().getBlockEntity(crafter) instanceof CrafterBlockEntity real && real.isSlotDisabled(4) && !real.isSlotDisabled(3)),
			"crafter slots are not set");

		// The player walks, stops for the click, and walks on.
		target = prepare(Map.of(at(1, 0, 1), "piston[facing=down]"), at(6, 0, 1)).getFirst();
		lookAt(Vec3.atBottomCenterOf(target));
		context.getInput().holdKey(GLFW.GLFW_KEY_W);
		context.waitTicks(8);
		BlockPos floor = target;
		lookAt(Vec3.atBottomCenterOf(floor));
		double from = context.computeOnClient(mc -> mc.player.getX());
		press();
		waitFor(() -> !onServer(floor).isAir(), "easy place while walking");
		context.waitTicks(10);
		check(context.computeOnClient(mc -> mc.player.getX()) < from - 0.5, "does not walk on");
		context.getInput().releaseKey(GLFW.GLFW_KEY_W);
		checkEasy("piston while walking", List.of(target), List.of("piston[facing=down]"));
		useKey(false);
	}

	private void easyPlaceInMenu(boolean on) {
		context.getInput().pressKey(GLFW.GLFW_KEY_B);
		context.waitTicks(3);
		click("Easy place");
		context.takeScreenshot("menu-easy-place-" + on);
		context.getInput().pressKey(GLFW.GLFW_KEY_ESCAPE);
		context.waitTicks(3);
		check(AutoBuild.config().easyPlace.get() == on, "the menu did not switch easy place to " + on);
	}

	/** Easy place on a server that makes it hard. */
	private void easyPlaceWith(HardServer.Trouble trouble) {
		for (String wanted : List.of("piston[facing=down]", "piston[facing=west]", "observer[facing=east]", "oak_stairs[facing=south]", "repeater[facing=east,delay=4]")) {
			// Once, and impatiently.
			for (int clicks : new int[] {1, 4}) {
				BlockPos target = prepare(Map.of(at(1, 0, 1), wanted), at(3, 0, 1)).getFirst();
				lookAt(Vec3.atBottomCenterOf(target));
				HardServer.trouble = trouble;
				context.waitTicks(10);
				HardServer.PACKETS.clear();
				for (int i = 0; i < clicks; i++) {
					press();
					context.waitTicks(3);
				}
				context.waitTicks(trouble == HardServer.Trouble.SLOW ? 80 : 40);
				checkEasy(trouble + ", " + clicks + " clicks, " + wanted, List.of(target), List.of(wanted));
				if (!wanted.startsWith("repeater")) {
					// The player already looks the right way for that one.
					checkSteps(wanted);
				}
			}
		}
		row(trouble);
		System.out.println("PASSED trouble " + trouble);
	}

	/** Placement stability with easy place: whoever gets pushed clicks only after a tick without any movement. */
	private void pushedAround() {
		fresh();
		HardServer.trouble = HardServer.Trouble.NONE;
		context.runOnClient(mc -> AutoBuild.config().easyPlace.set(true));
		String[] sides = {"north", "south", "east", "west", "up", "down"};
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 18; i++) {
			blocks.put(at(i % 6, 0, i / 6 * 2), "dispenser[facing=" + sides[(i + i / 6) % 6] + "]");
		}
		SchematicPlacement placement = place("pushed", blocks, at(nextX, GROUND, 0));
		give(blocks);
		start(placement, at(nextX + 1, GROUND, 1));
		HardServer.PACKETS.clear();
		for (int i = 0; i < 3000 && state() == State.RUNNING; i++) {
			context.waitTick();
			if (i % 14 == 0) {
				double way = i;
				context.runOnClient(mc -> mc.player.push(0.12 * Math.sin(way), 0, 0.12 * Math.cos(way)));
			}
		}
		compare(placement);
		Vec3 at = null;
		int still = 0;
		int pushed = 0;
		int clicks = 0;
		for (Object packet : HardServer.PACKETS) {
			if (packet instanceof ServerboundMovePlayerPacket move && move.hasPosition()) {
				Vec3 to = new Vec3(move.getX(0), move.getY(0), move.getZ(0));
				still = to.equals(at) ? still : -1;
				pushed += to.equals(at) ? 0 : 1;
				at = to;
			} else if (packet instanceof ServerboundClientTickEndPacket) {
				still++;
			} else if (packet instanceof ServerboundUseItemOnPacket) {
				clicks++;
				check(still > 0, "click " + clicks + " came while the player was moving");
			}
		}
		check(clicks >= 18 && pushed > 30, clicks + " clicks, moved in " + pushed + " ticks");
		System.out.println("PASSED trouble PUSHED, " + clicks + " clicks, moved in " + pushed + " ticks");
	}

	/** The same steps as in the Pawly client: turned view, one tick, another hotbar slot and back, click, look at the clicked block. Sideways pistons and observers get four ticks. */
	private void checkSteps(String wanted) {
		List<String> steps = new ArrayList<>();
		for (Object packet : HardServer.PACKETS) {
			if (packet instanceof ServerboundMovePlayerPacket move && move.hasRotation()) {
				boolean own = Math.abs(Mth.wrapDegrees(move.getYRot(0) - easyYaw)) < 0.01 && Math.abs(move.getXRot(0) - easyPitch) < 0.01;
				steps.add(own ? "own" : "turned");
			} else if (packet instanceof ServerboundSetCarriedItemPacket) {
				steps.add("slot");
			} else if (packet instanceof ServerboundUseItemOnPacket) {
				steps.add("click");
			} else if (packet instanceof ServerboundClientTickEndPacket) {
				steps.add("tick");
			}
		}
		String all = String.join(" ", steps);
		String wait = wanted.equals("piston[facing=west]") || wanted.equals("observer[facing=east]") ? "tick tick tick tick" : "tick";
		check(all.contains("turned " + wait + " slot slot click own tick"), wanted + " sent " + all);
	}

	/** Such a server decides itself. The player is told, and a block that needs no other view still works. */
	private void easyPlaceOnStrictServer() {
		for (String wanted : List.of("piston[facing=down]", "piston[facing=east]")) {
			BlockPos target = prepare(Map.of(at(1, 0, 1), wanted), at(3, 0, 1)).getFirst();
			lookAt(Vec3.atBottomCenterOf(target));
			HardServer.trouble = HardServer.Trouble.STRICT;
			context.waitTicks(10);
			press();
			context.waitTicks(30);
			boolean own = wanted.contains("east");
			checkEasy("strict server, " + wanted, List.of(target), List.of(own ? wanted : "air"));
			check(own || overlay().contains("took this block back"), "strict server says " + overlay());
		}
		System.out.println("PASSED trouble STRICT");
	}

	/** Holds the key and looks from block to block. */
	private void row(HardServer.Trouble trouble) {
		List<String> row = List.of("piston[facing=down]", "piston[facing=south]", "stone", "piston[facing=west]", "oak_stairs[facing=south]", "observer[facing=east]");
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		// From the ends to the middle, so that no placed block is in the way of the next.
		List<Integer> places = List.of(0, 5, 1, 4, 2, 3);
		for (int i = 0; i < row.size(); i++) {
			blocks.put(at(places.get(i), 0, 1), row.get(i));
		}
		List<BlockPos> targets = prepare(blocks, at(3, 0, 3));
		lookAt(Vec3.atBottomCenterOf(targets.getFirst()));
		HardServer.trouble = trouble;
		context.waitTicks(10);
		context.getInput().holdKey(GLFW.GLFW_KEY_U);
		for (BlockPos target : targets) {
			lookAt(Vec3.atBottomCenterOf(target));
			waitFor(() -> !onServer(target).isAir(), trouble + ", row: block at " + target);
		}
		context.getInput().releaseKey(GLFW.GLFW_KEY_U);
		context.waitTicks(60);
		checkEasy(trouble + ", row", targets, row);
	}

	/** Puts the use key on U, or back on its normal button. */
	private void useKey(boolean onU) {
		context.runOnClient(mc -> {
			mc.options.keyUse.setKey(onU ? InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_U) : mc.options.keyUse.getDefaultKey());
			KeyMapping.resetMapping();
		});
	}

	private void press() {
		context.getInput().pressKey(GLFW.GLFW_KEY_U);
	}

	/** The hint above the hotbar. By type, because a normal client has other field names. */
	private String overlay() {
		return context.computeOnClient(mc -> {
			String texts = "";
			for (Field field : Gui.class.getDeclaredFields()) {
				if (field.getType() == Component.class) {
					field.setAccessible(true);
					try {
						texts += field.get(mc.gui) instanceof Component text ? text.getString() : "";
					} catch (IllegalAccessException e) {
						throw new AssertionError(e);
					}
				}
			}
			return texts;
		});
	}

	private static Map<BlockPos, String> blocks(BlockPos first, String firstBlock, BlockPos second, String secondBlock) {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		blocks.put(first, firstBlock);
		blocks.put(second, secondBlock);
		return blocks;
	}

	/** Shows the schematic with air around the blocks, and gives their items, with dirt in the hand. Returns where the blocks belong. */
	private List<BlockPos> prepare(Map<BlockPos, String> blocks, BlockPos stand) {
		HardServer.trouble = HardServer.Trouble.NONE;
		fresh();
		Map<BlockPos, String> all = new LinkedHashMap<>(blocks);
		all.put(at(8, 3, 6), "air");
		place("easy", all, at(nextX, GROUND, 0));
		command("item replace entity @a hotbar.0 with dirt 5");
		int slot = 1;
		for (String block : blocks.values().stream().map(block -> block.replaceFirst("\\[.*", "")).distinct().toList()) {
			command("item replace entity @a hotbar." + slot++ + " with " + (block.equals("water") ? "water_bucket" : block + " 9"));
		}
		teleport(at(nextX, GROUND, 0).offset(stand));
		context.runOnClient(mc -> {
			AutoBuild.config().easyPlace.set(true);
			AutoBuild.config().debug.set(true);
			mc.player.getInventory().setSelectedSlot(0);
			mc.gui.setOverlayMessage(Component.empty(), false);
		});
		List<BlockPos> targets = blocks.keySet().stream().map(pos -> pos.offset(nextX, GROUND, 0)).toList();
		waitFor(() -> context.computeOnClient(mc -> !SchematicWorldHandler.getSchematicWorld().getBlockState(targets.getLast()).isAir()), "preview");
		context.waitTicks(5);
		return targets;
	}

	private void lookAt(Vec3 point) {
		context.runOnClient(mc -> {
			Vec3 look = point.subtract(mc.player.getEyePosition());
			mc.player.setYRot(Clicks.yaw(look));
			mc.player.setXRot(Clicks.pitch(look));
			easyYaw = mc.player.getYRot();
			easyPitch = mc.player.getXRot();
			moved = 0;
		});
	}

	/** These blocks and no others, the camera where the player left it, and a server that knows this view. */
	private void checkEasy(String what, List<BlockPos> targets, List<String> expected) {
		for (int i = 0; i < targets.size(); i++) {
			check(onServer(targets.get(i)).equals(state(expected.get(i))), what + " gave " + onServer(targets.get(i)) + ", " + overlay());
			BlockPos pos = targets.get(i);
			check(context.computeOnClient(mc -> mc.level.getBlockState(pos)).equals(onServer(pos)), what + ": the client sees another block");
		}
		BlockPos corner = at(nextX, GROUND, 0);
		long found = server.computeOnServer(s -> BlockPos.betweenClosedStream(corner, corner.offset(8, 3, 6)).map(s.overworld()::getBlockState)
			.filter(state -> !state.isAir() && (!(state.getBlock() instanceof LiquidBlock) || state.getFluidState().isSource())).count());
		check(found == expected.stream().filter(block -> !block.equals("air")).count(), what + " gave " + found + " blocks");
		check(moved == 0, what + " moved the camera by " + moved + " degrees");
		float[] view = server.computeOnServer(s -> {
			var player = s.getPlayerList().getPlayers().getFirst();
			return new float[] {player.getYRot(), player.getXRot()};
		});
		check(Math.abs(Mth.wrapDegrees(view[0] - easyYaw)) < 0.01 && Math.abs(view[1] - easyPitch) < 0.01, what + ": the server still has the view " + view[0] + " / " + view[1]);
		System.out.println("CHECKED easy place: " + what);
	}

	/** Gaps of two, three and one block, the last one upwards, over a hole that nobody gets out of. */
	private void parkour() {
		for (int run = 0; run < 4; run++) {
			fresh();
			BlockPos corner = at(nextX, GROUND + 5, 0);
			command("fill " + text(corner) + " " + text(corner.offset(9, 0, 4)) + " smooth_stone");
			command("fill " + text(corner.offset(12, 0, 2)) + " " + text(corner.offset(13, 0, 2)) + " smooth_stone");
			command("fill " + text(corner.offset(17, 0, 1)) + " " + text(corner.offset(18, 0, 3)) + " smooth_stone");
			command("fill " + text(corner.offset(20, 1, 1)) + " " + text(corner.offset(27, 1, 3)) + " smooth_stone");
			Map<BlockPos, String> blocks = Map.of(at(0, 1, 0), "stone", at(27, 2, 2), "gold_block");
			SchematicPlacement placement = place("parkour " + run, blocks, corner);
			give(blocks);
			boolean slowly = run == 3;
			context.runOnClient(mc -> {
				if (slowly) {
					AutoBuild.config().aimSpeed.reset();
				}
			});
			sprinted = false;
			lowest = Double.MAX_VALUE;
			start(placement, corner.offset(1, 1, 1));
			finish(placement.getName());
			compare(placement);
			check(lowest > corner.getY() + 0.9, "fell to " + lowest);
			check(sprinted, "never sprinted");
		}
		// Without Jump the other side is out of reach.
		fresh();
		BlockPos corner = at(nextX, GROUND + 5, 0);
		command("fill " + text(corner) + " " + text(corner.offset(4, 0, 4)) + " smooth_stone");
		command("fill " + text(corner.offset(7, 0, 0)) + " " + text(corner.offset(14, 0, 4)) + " smooth_stone");
		Map<BlockPos, String> blocks = Map.of(at(0, 1, 0), "stone", at(14, 1, 2), "gold_block");
		SchematicPlacement placement = place("no jump", blocks, corner);
		give(blocks);
		context.runOnClient(mc -> AutoBuild.config().jump.set(false));
		start(placement, corner.offset(1, 1, 1));
		waitFor(() -> state() != State.RUNNING, "stops without jump");
		check(status().contains("cannot be reached on foot"), status());
	}

	private void swims() {
		BlockPos corner = at(nextX, GROUND, 0);
		command("fill " + text(corner.offset(4, -2, -9)) + " " + text(corner.offset(20, -1, 25)) + " water");
		command("fill " + text(corner.offset(12, -2, 11)) + " " + text(corner.offset(14, -1, 13)) + " dirt");
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(13, 0, 12), "gold_block");
		SchematicPlacement placement = place("water", blocks, corner);
		give(blocks);
		context.runOnClient(mc -> AutoBuild.config().jump.set(false));
		start(placement, corner.offset(1, 0, 1));
		finish("water");
		compare(placement);
	}

	/** Without Jump and with a support block, it crosses a hole on a row of blocks. */
	private void bridges() {
		BlockPos corner = at(nextX, GROUND + 5, 0);
		command("fill " + text(corner) + " " + text(corner.offset(4, 0, 4)) + " smooth_stone");
		command("fill " + text(corner.offset(8, 0, 0)) + " " + text(corner.offset(15, 0, 4)) + " smooth_stone");
		Map<BlockPos, String> blocks = Map.of(at(0, 1, 0), "stone", at(15, 1, 2), "gold_block");
		SchematicPlacement placement = place("bridge", blocks, corner);
		give(blocks);
		command("give @a packed_ice 9");
		context.runOnClient(mc -> {
			AutoBuild.config().jump.set(false);
			AutoBuild.config().support.set(Blocks.PACKED_ICE);
		});
		start(placement, corner.offset(1, 1, 1));
		finish("bridge");
		compare(placement);
		check(status().contains("Supports to remove: 3"), status());
	}

	/** High on the side of a tower. The only way is up on its own blocks. */
	private void climbs() {
		BlockPos corner = at(nextX, GROUND, 0);
		command("fill " + text(corner.offset(5, 0, 5)) + " " + text(corner.offset(5, 10, 5)) + " smooth_stone");
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(5, 9, 4), "gold_block");
		SchematicPlacement placement = place("climb", blocks, corner);
		give(blocks);
		command("give @a packed_ice 20");
		context.runOnClient(mc -> AutoBuild.config().support.set(Blocks.PACKED_ICE));
		start(placement, corner.offset(1, 0, 1));
		finish("climb");
		compare(placement);
		int supports = 20 - count("packed_ice");
		check(supports >= 3 && supports <= 5, "used " + supports + " blocks to climb");
	}

	private void sells() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "glass", at(3, 0, 3), "glass", at(0, 0, 3), "tuff");
		FakeMarket.LISTINGS.put("glass stack", List.of(FakeMarket.stack(Items.GLASS, 64, "$ 1K")));
		SchematicPlacement placement = place("sell", blocks, at(nextX, GROUND, 0));
		// The player may break it and go on, so the tuff has to stay.
		BlockPos wrong = at(nextX, GROUND, 3);
		command("setblock " + text(wrong) + " bricks");
		List<String> kept = List.of("stone 3", "diamond_pickaxe", "cooked_beef 7", "ender_pearl 16", "diamond 3", "iron_block 2", "golden_apple 5",
			"dirt[custom_name=\"Mine\"] 64", "packed_ice 64", "water_bucket", "shulker_box", "experience_bottle 4", "ancient_debris 2", "gravel[enchantment_glint_override=true] 5", "tuff 64");
		for (int slot = 0; slot < 36; slot++) {
			command("item replace entity @a container." + slot + " with " + (slot < kept.size() ? kept.get(slot) : slot % 2 == 0 ? "bucket 16" : "cobblestone[lore=[\"Worth: $ 6\"]] 64"));
		}
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useOrders.set(false);
			AutoBuild.config().support.set(Blocks.PACKED_ICE);
		});
		context.waitTicks(3);
		context.runOnClient(mc -> check(mc.player.getInventory().getFreeSlot() < 0, "not full: " + mc.player.getInventory().getNonEquipmentItems()));
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> status().contains("Your inventory is full"), "full without /sell");
		check(FakeMarket.LOG.isEmpty(), "used " + FakeMarket.LOG);
		context.runOnClient(mc -> {
			AutoBuild.config().sell.set(true);
			// All stacks together take longer than a menu may take to open.
			AutoBuild.config().inventorySpeed.set(600, 600);
			AutoBuild.builder().toggle();
			AutoBuild.builder().toggle();
		});
		waitFor(() -> status().contains("Different in the world: 1, first: Tuff"), "all but the tuff");
		check(blocks() == 3, blocks() + " blocks built");
		check(FakeMarket.LOG.equals(List.of("/sell", "sold {minecraft:bucket=160, minecraft:cobblestone=704, minecraft:stone=2}", "/ah glass stack", "listing 0", "confirm",
			"closed Auction (Page 1)")), "went like this: " + FakeMarket.LOG);
		for (String item : kept.subList(1, kept.size())) {
			String name = item.replaceFirst("[\\[ ].*", "");
			int many = item.contains(" ") ? Integer.parseInt(item.substring(item.lastIndexOf(' ') + 1)) : 1;
			check(count(name) == many, "had " + item + ", but now " + count(name));
		}
		check(count("glass") == 62, count("glass") + " glass left");
	}

	private void buysEverythingAtOnce() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "glass", at(3, 0, 0), "bricks", at(3, 0, 3), "stone");
		FakeMarket.LISTINGS.put("glass stack", List.of(FakeMarket.stack(Items.GLASS, 64, "$ 1K")));
		FakeMarket.LISTINGS.put("bricks stack", List.of(FakeMarket.stack(Items.BRICKS, 16, "$ 1K"), FakeMarket.stack(Items.BRICKS, 64, "$ 4K")));
		FakeMarket.LISTINGS.put("stone stack", List.of(FakeMarket.stack(Items.STONE, 64, "$ 1K")));
		SchematicPlacement placement = place("trip", blocks, at(nextX, GROUND, 0));
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useOrders.set(false);
		});
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> FakeMarket.LOG.stream().filter("confirm"::equals).count() == 3, "three purchases");
		check(blocks() == 0, "it built " + blocks() + " blocks between two purchases");
		finish("trip");
		compare(placement);
		check(FakeMarket.LOG.equals(List.of("/ah glass stack", "listing 0", "confirm", "/ah bricks stack", "listing 1", "confirm", "/ah stone stack", "listing 0", "confirm",
			"closed Auction (Page 1)")) && count("bricks") == 63, "went like this: " + FakeMarket.LOG);
	}

	/** Farther than one path search gets on open ground. */
	private void walksToDistantBlocks() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(0, 0, 66), "stone", at(2, 0, 66), "stone");
		SchematicPlacement placement = place("distant", blocks, at(nextX, GROUND, 0));
		give(blocks);
		start(placement, at(nextX + 1, GROUND, 1));
		finish("distant");
		compare(placement);
	}

	private void blockOrder() {
		Map<BlockPos, String> row = new LinkedHashMap<>();
		for (int x = 0; x < 24; x++) {
			row.put(at(x, 0, 0), "stone");
		}
		row.put(at(0, 0, 2), "air");
		for (Config.Order order : Config.Order.values()) {
			fresh();
			context.runOnClient(mc -> AutoBuild.config().blockOrder.set(order));
			SchematicPlacement placement = place(order.toString(), row, at(nextX, GROUND, 0));
			give(row);
			start(placement, at(nextX + 1, GROUND, 1));
			waitFor(() -> onServer(at(nextX + 23, GROUND, 0)).is(Blocks.STONE), "far end");
			check(onServer(at(nextX + 12, GROUND, 0)).is(Blocks.STONE) == (order == Config.Order.CLOSEST), order + " came to the far end with " + blocks() + " blocks");
			finish(order.toString());
			compare(placement);
		}
	}

	/** Earlier versions stopped as soon as the closest block was in reach, and started with the few blocks in reach from the start. */
	private void walksLittle() {
		Map<BlockPos, String> floor = new LinkedHashMap<>();
		Map<BlockPos, String> groups = new LinkedHashMap<>();
		for (int x = 0; x < 14; x++) {
			for (int z = 0; z < 14; z++) {
				floor.put(at(x, 0, z), "stone");
				if (x % 9 < 4 && z % 9 < 4) {
					groups.put(at(x, 0, z), "stone");
				}
			}
		}
		walksLittle("floor", floor, at(0, 0, 0), 8);
		walksLittle("groups", groups, at(6, 0, 6), 6);
	}

	private void walksLittle(String name, Map<BlockPos, String> blocks, BlockPos from, int most) {
		fresh();
		SchematicPlacement placement = place(name, blocks, at(nextX, GROUND, 0));
		give(blocks);
		clicks.clear();
		start(placement, from.offset(nextX, GROUND, 0));
		int walks = 0;
		boolean walked = false;
		Vec3 first = null;
		for (int i = 0; i < 4000 && state() == State.RUNNING; i++) {
			boolean walking = status().startsWith("Walking");
			walks += walking && !walked ? 1 : 0;
			walked = walking;
			first = first == null && !clicks.isEmpty() ? context.computeOnClient(mc -> mc.player.position()) : first;
			context.waitTick();
		}
		finish(name);
		compare(placement);
		System.out.println("CHECKED walks " + name + ": " + walks + ", first block placed from " + first.subtract(nextX, GROUND, 0));
		check(walks <= most, walks + " walks for " + name);
		check(first.distanceTo(Vec3.atBottomCenterOf(from.offset(nextX, GROUND, 0))) > 2, "did not go to the middle first, but built from " + first.subtract(nextX, GROUND, 0));
	}

	/** There is no room for the body in the middle of that block, at that height. */
	private void startsOnTheLowHalfOfAStair() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(9, 0, 9), "stone");
		SchematicPlacement placement = place("low half", blocks, at(nextX, GROUND, 0));
		give(blocks);
		BlockPos stair = at(nextX + 4, GROUND, 4);
		command("setblock " + text(stair) + " oak_stairs[facing=east]");
		command("tp @a " + (stair.getX() + 0.35) + " " + (stair.getY() + 0.5) + " " + (stair.getZ() + 0.5));
		context.waitTicks(10);
		check(context.computeOnClient(mc -> mc.player.onGround() && mc.player.getY() == stair.getY() + 0.5), "not on the low half");
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		context.waitTicks(2);
		finish("low half");
		compare(placement);
	}

	/** Three purchases of the same item. It searches again only when the server closed the list or somebody else was faster. */
	private void buysAgainFromTheOpenList() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 40; i++) {
			blocks.put(at(i % 7, 0, i / 7), "glass");
		}
		List<String> first = List.of("/ah glass stack", "listing 0", "confirm");
		for (String way : List.of("list", "closed", "same", "taken")) {
			fresh();
			// The third one is too dear next to the first one, also when that is sold.
			FakeMarket.LISTINGS.put("glass stack", List.of(FakeMarket.stack(Items.GLASS, 16, "$ 1K"), FakeMarket.stack(Items.GLASS, 16, "$ 1.5K"),
				FakeMarket.stack(Items.GLASS, 16, "$ 2.5K"), FakeMarket.stack(Items.GLASS, 16, "$ 1.9K")));
			FakeMarket.after = way.equals("closed") ? FakeMarket.After.CLOSED : way.equals("same") ? FakeMarket.After.SAME : FakeMarket.After.LIST;
			FakeMarket.taken = way.equals("taken") ? 1 : 0;
			SchematicPlacement placement = place("again " + way, blocks, at(nextX, GROUND, 0));
			context.runOnClient(mc -> {
				AutoBuild.config().supplies.set(Config.Supplies.DONUT);
				AutoBuild.config().useOrders.set(false);
			});
			start(placement, at(nextX + 3, GROUND, 2));
			waitFor(() -> count("glass") == 48, "three purchases, " + way);
			finish(placement.getName());
			compare(placement);
			List<String> wanted = new ArrayList<>(way.equals("same") ? List.of("/ah glass stack", "listing 0", "listing 0", "listing 1") : first);
			if (way.equals("closed")) {
				wanted.addAll(first);
				wanted.addAll(first);
			} else {
				wanted.addAll(way.equals("list") ? List.of("listing 0", "confirm", "listing 1", "confirm")
					: way.equals("taken") ? List.of("taken", "/ah glass stack", "listing 0", "confirm", "listing 0", "confirm") : List.of());
				wanted.add("closed Auction (Page 1)");
			}
			check(FakeMarket.LOG.equals(wanted), way + " went like this: " + FakeMarket.LOG);
		}
	}

	/** Other items fill the first page, and listings above the buy limit the second one. */
	private void looksAtTheNextPages() {
		Map<BlockPos, String> blocks = new LinkedHashMap<>();
		for (int i = 0; i < 20; i++) {
			blocks.put(at(i % 5, 0, i / 5), "glass");
		}
		for (String way : List.of("list", "same", "arrow stays", "no arrow", "off")) {
			fresh();
			boolean sold = way.equals("list") || way.equals("same");
			List<ItemStack> listings = new ArrayList<>();
			for (int i = 0; i < 46; i++) {
				listings.add(FakeMarket.stack(Items.GLASS_PANE, 64, "$ " + (i + 1)));
			}
			if (sold) {
				listings.removeLast();
				for (int i = 0; i < 45; i++) {
					listings.add(FakeMarket.stack(Items.GLASS, 16, "$ " + (i + 2) + "M"));
				}
				listings.add(FakeMarket.stack(Items.GLASS, 16, "$ 1.1K"));
				listings.add(FakeMarket.stack(Items.GLASS, 16, "$ 1K"));
			}
			FakeMarket.LISTINGS.put("glass stack", listings);
			FakeMarket.LISTINGS.put("glass", List.of(FakeMarket.stack(Items.GLASS, 16, "$ 1K"), FakeMarket.stack(Items.GLASS, 16, "$ 1K")));
			FakeMarket.after = way.equals("same") ? FakeMarket.After.SAME : FakeMarket.After.LIST;
			FakeMarket.arrowStays = way.equals("arrow stays");
			SchematicPlacement placement = place("pages " + way, blocks, at(nextX, GROUND, 0));
			context.runOnClient(mc -> {
				AutoBuild.config().supplies.set(Config.Supplies.DONUT);
				AutoBuild.config().useOrders.set(false);
				AutoBuild.config().nextPage.set(!way.equals("off"));
			});
			start(placement, at(nextX + 2, GROUND, 2));
			finish(placement.getName());
			compare(placement);
			List<String> twice = List.of("listing 0", "confirm", "listing 0", "confirm", "closed Auction (Page 1)");
			List<String> wanted = new ArrayList<>(List.of("/ah glass stack"));
			if (way.equals("same")) {
				wanted.addAll(List.of("button 53", "button 53", "listing 0", "listing 0", "closed Auction (Page 1)"));
			} else if (sold) {
				wanted.addAll(List.of("button 53", "button 53", "listing 0", "confirm", "button 53", "button 53", "listing 0", "confirm", "closed Auction (Page 1)"));
			} else {
				wanted.addAll(way.equals("off") ? List.of() : way.equals("no arrow") ? List.of("button 53") : List.of("button 53", "button 53"));
				wanted.add("/ah glass");
				wanted.addAll(twice);
			}
			check(FakeMarket.LOG.equals(wanted), way + " went like this: " + FakeMarket.LOG);
		}
	}

	/** Also when the delay is longer than the time a page may take to open. */
	private void waitsOnTheOrderPages() {
		int[] took = new int[2];
		for (int on = 0; on < 2; on++) {
			fresh();
			boolean delay = on == 1;
			FakeMarket.ORDERED.add(new ItemStack(Items.STONE, 64));
			SchematicPlacement placement = place("order delay " + delay, Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone"), at(nextX, GROUND, 0));
			context.runOnClient(mc -> {
				AutoBuild.config().supplies.set(Config.Supplies.DONUT);
				AutoBuild.config().orderWait.set(3, 3);
				AutoBuild.config().orderDelay.set(delay);
				AutoBuild.config().orderDelayTime.set(4000, 4000);
			});
			start(placement, at(nextX + 1, GROUND, 1));
			waitFor(() -> FakeMarket.LOG.contains("/order"), "orders");
			while (!FakeMarket.LOG.contains("collect") && took[on] < 1000) {
				context.waitTick();
				took[on]++;
			}
			finish(placement.getName());
			compare(placement);
			check(FakeMarket.LOG.equals(List.of("/order", "collect", "closed Orders -> Collect Items")), "went like this: " + FakeMarket.LOG);
		}
		System.out.println("CHECKED order delay, ticks from /order to the items: off " + took[0] + ", 4 pages with 80 ticks " + took[1]);
		check(took[0] < 80 && took[1] >= 320 && took[1] < 400, "wrong delay");
	}

	/** Not for the other end of the layer, and not for the next layer, before it gets there. */
	private void buysOnlyForTheBlocksAround() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "glass", at(3, 0, 0), "glass", at(30, 0, 0), "bricks", at(0, 1, 0), "stone", at(0, 0, 3), "air");
		for (Map.Entry<String, Item> item : Map.of("glass", Items.GLASS, "bricks", Items.BRICKS, "stone", Items.STONE).entrySet()) {
			FakeMarket.LISTINGS.put(item.getKey() + " stack", List.of(FakeMarket.stack(item.getValue(), 64, "$ 1K")));
		}
		SchematicPlacement placement = place("around", blocks, at(nextX, GROUND, 0));
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useOrders.set(false);
		});
		start(placement, at(nextX + 1, GROUND, 1));
		List<String> wanted = new ArrayList<>();
		int built = 0;
		for (String item : List.of("glass", "bricks", "stone")) {
			waitFor(() -> FakeMarket.LOG.contains("/ah " + item + " stack"), "goes to buy " + item);
			check(blocks() == built, item + " with " + blocks() + " blocks built");
			built += item.equals("glass") ? 2 : 1;
			wanted.addAll(List.of("/ah " + item + " stack", "listing 0", "confirm", "closed Auction (Page 1)"));
		}
		finish("around");
		compare(placement);
		check(FakeMarket.LOG.equals(wanted), "went like this: " + FakeMarket.LOG);

		// Only as much as the near ones need, too.
		fresh();
		Map<BlockPos, String> row = new LinkedHashMap<>(Map.of(at(0, 0, 0), "glass"));
		for (int i = 0; i < 70; i++) {
			row.put(at(25 + i % 10, 0, i / 10), "glass");
		}
		server.runOnServer(s -> s.getPlayerList().op(s.getPlayerList().getPlayers().getFirst().nameAndId()));
		context.runOnClient(mc -> AutoBuild.config().supplies.set(Config.Supplies.GIVE));
		start(place("amount", row, at(nextX, GROUND, 0)), at(nextX + 1, GROUND, 1));
		waitFor(() -> blocks() > 0, "first block");
		check(sent.equals(List.of("give @s minecraft:glass 64")), "sent " + sent);
		context.runOnClient(mc -> AutoBuild.builder().cancel("Enough"));
	}

	/** The button is wherever the chest is, also when chests were ordered. */
	private void findsTheChestOfAnOrder() {
		for (int slot : new int[] {4, 24, 13}) {
			fresh();
			FakeMarket.chest = slot;
			FakeMarket.ORDERED.add(new ItemStack(Items.CHEST, 8));
			SchematicPlacement placement = place("chest in slot " + slot, Map.of(at(0, 0, 0), "chest[facing=north,type=single]", at(3, 0, 3), "air"), at(nextX, GROUND, 0));
			context.runOnClient(mc -> {
				AutoBuild.config().supplies.set(Config.Supplies.DONUT);
				AutoBuild.config().easyPlace.set(true);
			});
			start(placement, at(nextX + 1, GROUND, 1));
			finish(placement.getName());
			compare(placement);
			check(FakeMarket.LOG.equals(List.of("/order", "collect", "closed Orders -> Collect Items")), "slot " + slot + " went like this: " + FakeMarket.LOG);
		}
	}

	/** Messages show above the status. Only what is wider than the screen goes to chat, in red. */
	private void messagesStayOutOfTheChat() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone");
		FakeMarket.LISTINGS.put("stone stack", List.of(FakeMarket.stack(Items.STONE, 64, "$ 31.2K")));
		context.getInput().resizeWindow(1280, 720);
		draw(false);
		SchematicPlacement placement = place("messages", blocks, at(nextX, GROUND, 0));
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useOrders.set(false);
		});
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> news().equals("Auto Build started: messages, from layer 1 of 1"), "start message");
		waitFor(() -> news().equals("Bought 64 Stone for $31.2K"), "purchase message");
		command("say The chat has to stay above the lines of AutoBuild, or nobody can read it");
		chat.clear();
		waitFor(() -> blocks() > 0, "first block");
		draw(true);
		context.waitTicks(2);
		context.takeScreenshot("messages");
		draw(false);
		finish("messages");
		compare(placement);
		check(chat.isEmpty(), "in the chat: " + chat);

		fresh();
		context.runOnClient(mc -> {
			AutoBuild.config().supplies.set(Config.Supplies.DONUT);
			AutoBuild.config().useOrders.set(false);
		});
		start(place("nothing", Map.of(at(0, 0, 0), "bricks", at(3, 0, 3), "glass"), at(nextX, GROUND, 0)), at(nextX + 1, GROUND, 1));
		waitFor(() -> news().equals("Could not get Bricks: none for sale"), "failure message");
		waitFor(() -> news().equals("Could not get Glass: none for sale"), "failure message of the other item");
		waitFor(() -> news().isEmpty(), "message goes away");
		// Each item is only news once, however often it tries again.
		FakeMarket.LOG.clear();
		waitFor(() -> {
			check(news().isEmpty(), "again: " + news());
			return FakeMarket.LOG.contains("/ah bricks") && FakeMarket.LOG.contains("/ah glass") && title().isEmpty() && status().contains("Retry in");
		}, "second try");
		check(chat.isEmpty(), "in the chat: " + chat);
		context.runOnClient(mc -> AutoBuild.builder().cancel("Cancelled"));

		place("on top", blocks, at(nextX, GROUND, 0));
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		waitFor(() -> status().equals("Auto Build failed: " + Builder.OVERLAP), "overlap message");
		draw(true);
		context.waitTicks(2);
		context.takeScreenshot("messages-long");
		check(chat.size() == 1 && chat.getFirst().getString().equals("[AutoBuild] Auto Build failed: " + Builder.OVERLAP)
			&& chat.getFirst().getSiblings().getFirst().getStyle().getColor().equals(TextColor.fromLegacyFormat(ChatFormatting.RED)), "in the chat: " + chat);
		context.getInput().resizeWindow(320, 240);
	}

	private String news() {
		return context.computeOnClient(mc -> AutoBuild.builder().news());
	}

	private void drinksSpeed() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone");
		SchematicPlacement placement = place("potion", blocks, at(nextX, GROUND, 0));
		give(blocks);
		command("give @a potion[potion_contents={potion:\"minecraft:healing\"}]");
		command("give @a potion[potion_contents={potion:\"minecraft:swiftness\"}] 1");
		command("give @a potion[potion_contents={potion:\"minecraft:swiftness\"}] 1");
		context.runOnClient(mc -> AutoBuild.config().speedPotion.set(true));
		start(placement, at(nextX + 1, GROUND, 1));
		finish("potion");
		compare(placement);
		check(server.computeOnServer(s -> s.getPlayerList().getPlayers().getFirst().hasEffect(MobEffects.SPEED)), "no speed");
		check(count("potion") == 2 && count("glass_bottle") == 1, count("potion") + " potions left");
		command("effect clear @a");
	}

	/** Background and AFK performance change two options of the game while it builds, and only then. */
	private void whileThePlayerIsAway() {
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 3), "stone");
		SchematicPlacement placement = place("away", blocks, at(nextX, GROUND, 0));
		command("give @a stone 1");
		int normal = context.computeOnClient(mc -> {
			AutoBuild.config().afk.set(true);
			mc.options.pauseOnLostFocus = true;
			return mc.getFramerateLimitTracker().getFramerateLimit();
		});
		start(placement, at(nextX + 1, GROUND, 1));
		waitFor(() -> status().contains("Missing 1 Stone"), "away is half done");
		context.runOnClient(mc -> {
			mc.getFramerateLimitTracker().latestInputTime = 0;
			mc.setWindowActive(false);
		});
		// The game opens its pause menu while it draws, after half a second.
		draw(true);
		long opens = System.currentTimeMillis() + 1000;
		waitFor(() -> System.currentTimeMillis() > opens, "half a second");
		context.runOnClient(mc -> {
			check(mc.screen == null, "a menu opened: " + mc.screen);
			// Saved options would stay changed after a crash.
			check(mc.options.pauseOnLostFocus, "changed the option of the player");
			check(mc.getFramerateLimitTracker().getFramerateLimit() == 15, "FPS limit is " + mc.getFramerateLimitTracker().getFramerateLimit());
			mc.setWindowActive(true);
			mc.getFramerateLimitTracker().onInputReceived();
		});
		context.waitTicks(3);
		check(context.computeOnClient(mc -> mc.getFramerateLimitTracker().getFramerateLimit()) == normal, "the FPS limit stays");
		command("give @a stone 1");
		finish("away");
		compare(placement);
		context.runOnClient(mc -> mc.setWindowActive(false));
		waitFor(() -> context.computeOnClient(mc -> mc.screen instanceof PauseScreen), "pause menu without a build");
		context.runOnClient(mc -> {
			mc.setWindowActive(true);
			mc.options.pauseOnLostFocus = false;
			mc.setScreen(null);
		});
	}

	private void creative() {
		command("gamemode creative @a");
		Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "sticky_piston[facing=up]", at(3, 0, 3), "observer[facing=down]");
		SchematicPlacement placement = place("creative", blocks, at(nextX, GROUND, 0));
		start(placement, at(nextX + 1, GROUND, 1));
		finish("creative");
		compare(placement);
		command("gamemode survival @a");
	}

	/** Asks first, then builds over a real connection. */
	private void dedicatedServer() throws IOException {
		context.runOnClient(mc -> AutoBuild.config().allowedServers.clear());
		try (TestDedicatedServerContext dedicated = context.worldBuilder().createServer(); TestServerConnection connection = dedicated.connect()) {
			server = dedicated;
			connection.getClientWorld().waitForChunksRender();
			fresh();
			command("gamemode survival @a");
			Map<BlockPos, String> blocks = Map.of(at(0, 0, 0), "stone", at(3, 0, 0), "piston[facing=up]", at(3, 0, 3), "observer[facing=north]");
			SchematicPlacement placement = place("server", blocks, at(nextX, GROUND, 0));
			give(blocks);
			teleport(at(nextX + 1, GROUND, 1));
			context.getInput().pressKey(GLFW.GLFW_KEY_H);
			context.waitTicks(3);
			check(state() == State.OFF && context.computeOnClient(mc -> mc.screen instanceof AskScreen), "no question before building on a server");
			screenshot("server-question");
			context.waitTicks(20);
			context.clickScreenButton("It is allowed");
			waitFor(() -> state() == State.RUNNING, "starts after the answer");
			finish("server");
			compare(placement);
			useKey(true);
			for (Direction side : Direction.values()) {
				easy("piston[facing=" + side.getName() + "]");
			}
			useKey(false);
			suppliesOnServer("plain names");
			coloredItemNames(true);
			suppliesOnServer("colored names");
			coloredItemNames(false);
			System.out.println("PASSED server");
		}
	}

	/** Every way to get food and blocks, over a real connection: the server disconnects for a wrong character in a command. */
	private void suppliesOnServer(String name) {
		server.runOnServer(s -> s.getPlayerList().op(s.getPlayerList().getPlayers().getFirst().nameAndId()));
		for (Config.Supplies supplies : List.of(Config.Supplies.GIVE, Config.Supplies.DONUT, Config.Supplies.HUGO)) {
			fresh();
			FakeMarket.LISTINGS.put("steak stack", List.of(FakeMarket.stack(Items.COOKED_BEEF, 64, "$ 30K")));
			FakeMarket.LISTINGS.put("block of quartz stack", List.of(FakeMarket.stack(Items.QUARTZ_BLOCK, 16, "$ 1K")));
			SchematicPlacement placement = place(name + " " + supplies, Map.of(at(0, 0, 0), "quartz_block", at(3, 0, 3), "quartz_block"), at(nextX, GROUND, 0));
			context.runOnClient(mc -> {
				AutoBuild.config().supplies.set(supplies);
				AutoBuild.config().autoEat.set(Config.Food.STEAK);
				AutoBuild.config().debug.set(true);
			});
			start(placement, at(nextX + 1, GROUND, 1));
			waitFor(() -> state() != State.RUNNING, name + " " + supplies);
			String kicked = context.computeOnClient(mc -> mc.screen instanceof DisconnectedScreen ? mc.screen.getNarrationMessage().getString() : "");
			check(kicked.isEmpty(), name + ", " + supplies + ": " + kicked);
			finish(placement.getName());
			compare(placement);
			check(supplies == Config.Supplies.GIVE ? FakeMarket.LOG.isEmpty()
				: FakeMarket.LOG.containsAll(List.of("/ah steak stack", "/ah block of quartz stack")), supplies + " asked for " + FakeMarket.LOG);
		}
	}

	/** A resource pack that puts color codes into item names, as many packs do. */
	private void coloredItemNames(boolean on) throws IOException {
		var loaded = context.computeOnClient(mc -> {
			Path pack = mc.getResourcePackDirectory().resolve("colored");
			Files.createDirectories(pack.resolve("assets/minecraft/lang"));
			int format = SharedConstants.getCurrentVersion().packVersion(PackType.CLIENT_RESOURCES).major();
			Files.writeString(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"\",\"min_format\":" + format + ",\"max_format\":" + format + "}}");
			Files.writeString(pack.resolve("assets/minecraft/lang/en_us.json"),
				"{\"item.minecraft.cooked_beef\":\"\\u00a76Steak\",\"block.minecraft.quartz_block\":\"\\u00a7lBlock of Quartz\"}");
			mc.getResourcePackRepository().reload();
			check(on ? mc.getResourcePackRepository().addPack("file/colored") : mc.getResourcePackRepository().removePack("file/colored"), "no resource pack");
			return mc.reloadResourcePacks();
		});
		waitFor(loaded::isDone, "resource pack loads");
		context.waitTicks(20);
		check(context.computeOnClient(mc -> new ItemStack(Items.COOKED_BEEF).getItemName().getString()).equals(on ? "\u00a76Steak" : "Steak"), "resource pack is not " + on);
	}

	// ---- helpers ----

	private int count(String item) {
		return context.computeOnClient(mc -> mc.player.getInventory().countItem(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item))));
	}

	/** In every test: the camera never stops on an axis and never turns faster than the option allows. */
	private void watchCamera(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		if (AutoBuild.builder().state() != State.RUNNING) {
			// The player's own camera.
			lastYaw = mc.player.getYRot();
			lastPitch = mc.player.getXRot();
			return;
		}
		sprinted |= mc.player.isSprinting();
		lowest = Math.min(lowest, mc.player.getY());
		float yaw = mc.player.getYRot();
		float pitch = mc.player.getXRot();
		if (yaw != lastYaw) {
			boolean onAxis = Math.abs(yaw - Math.round(yaw / 90) * 90F) < 0.01;
			double step = Math.abs(Mth.wrapDegrees(yaw - lastYaw));
			fastest = Math.max(fastest, step);
			// Blocks with a direction get the camera at once.
			Plan plan = AutoBuild.builder().plan();
			boolean flicks = AutoBuild.config().flick.get() && plan != null && plan.cells.stream().anyMatch(cell -> Fit.hasDirection(cell.wanted));
			if (onAxis || !flicks && step > AutoBuild.config().aimSpeed.hi() + 1) {
				badCamera = "yaw went from " + lastYaw + " to " + yaw;
			}
			turns++;
		}
		moves += yaw != lastYaw || pitch != lastPitch ? 1 : 0;
		if (pitch != lastPitch && Math.abs(pitch) > 89.9) {
			badCamera = "pitch " + pitch;
		}
		lastYaw = yaw;
		lastPitch = pitch;
	}

	private void hunger(int level) {
		server.runOnServer(s -> s.getPlayerList().getPlayers().getFirst().getFoodData().setFoodLevel(level));
	}

	private String title() {
		return context.computeOnClient(mc -> mc.screen instanceof ContainerScreen ? mc.screen.getTitle().getString() : "");
	}

	private static BlockPos at(int x, int y, int z) {
		return new BlockPos(x, y, z);
	}

	private static String text(BlockPos pos) {
		return pos.getX() + " " + pos.getY() + " " + pos.getZ();
	}

	private static void check(boolean ok, String message) {
		if (!ok) {
			throw new AssertionError(message);
		}
	}

	private static BlockState state(String text) {
		try {
			return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
		} catch (Exception e) {
			throw new IllegalArgumentException(text, e);
		}
	}

	/** Default settings, an empty inventory and an untouched piece of ground. */
	private void fresh() {
		nextX += 48;
		fastest = 0;
		crouched = null;
		otherModTicks = -1;
		FakeMarket.reset();
		sent.clear();
		chat.clear();
		hunger(20);
		removePlacements();
		context.runOnClient(mc -> {
			AutoBuild.builder().cancel("Next test");
			AutoBuild.config().all.forEach(setting -> setting.reset());
			// Quick but still legal settings. The pause test uses the defaults.
			AutoBuild.config().planTime.set(20, 20);
			AutoBuild.config().placeDelay.set(1, 1);
			AutoBuild.config().aimSpeed.set(60, 90);
			AutoBuild.config().hotbarDelay.set(0, 0);
			AutoBuild.config().commandDelay.set(0.5, 0.5);
			AutoBuild.config().afk.set(false);
		});
		command("clear @a");
		teleport(at(nextX, GROUND, 0));
	}

	private void removePlacements() {
		context.runOnClient(mc -> {
			var manager = DataManager.getSchematicPlacementManager();
			new ArrayList<>(manager.getAllSchematicsPlacements()).forEach(manager::removeSchematicPlacement);
		});
	}

	private SchematicPlacement place(String name, Map<BlockPos, String> blocks, BlockPos origin) {
		return context.computeOnClient(mc -> {
			BlockPos max = BlockPos.ZERO;
			for (BlockPos pos : blocks.keySet()) {
				max = BlockPos.max(max, pos);
			}
			AreaSelection area = new AreaSelection();
			area.setName(name);
			area.addSubRegionBox(new Box(BlockPos.ZERO, max, name), true);
			LitematicaSchematic schematic = LitematicaSchematic.createEmptySchematic(area, "Test");
			blocks.forEach((pos, text) -> schematic.getSubRegionContainer(name).set(pos.getX(), pos.getY(), pos.getZ(), state(text)));
			SchematicPlacement placement = SchematicPlacement.createFor(schematic, origin, name, true, true);
			DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false);
			return placement;
		});
	}

	private void give(Map<BlockPos, String> blocks) {
		Map<String, Integer> items = new LinkedHashMap<>();
		blocks.values().forEach(text -> {
			BlockState state = state(text);
			if (!Fit.isSecondHalf(state) && Fit.hasItem(state)) {
				items.merge(BuiltInRegistries.ITEM.getKey(state.getBlock().asItem()).toString(), Fit.itemsMissing(state("air"), state), Integer::sum);
			}
		});
		items.forEach((item, count) -> command("give @a " + item + " " + count));
		context.waitTicks(3);
	}

	private void buildAll(String name, Map<BlockPos, String> blocks) {
		SchematicPlacement placement = place(name, blocks, at(nextX, GROUND, 0));
		give(blocks);
		start(placement, at(nextX + 1, GROUND, 2));
		finish(name);
		compare(placement);
	}

	private void start(SchematicPlacement placement, BlockPos feet) {
		teleport(feet);
		context.getInput().pressKey(GLFW.GLFW_KEY_H);
		context.waitTicks(2);
		check(state() == State.RUNNING, placement.getName() + " did not start: " + status());
	}

	private void finish(String name) {
		waitFor(() -> state() != State.RUNNING, name + " finishes");
		if (!status().startsWith("Done. ")) {
			screenshot("failed-" + name);
			throw new AssertionError(name + ": " + status() + "\n" + context.computeOnClient(mc -> AutoBuild.builder().plan() == null ? "" : AutoBuild.builder().plan().cells.stream()
				.filter(cell -> cell.status != Fit.Status.DONE).map(cell -> cell.pos.toShortString() + " " + cell.wanted + " " + cell.status + " " + cell.blocked)
				.collect(java.util.stream.Collectors.joining("\n"))));
		}
	}

	private void screenshot(String name) {
		context.getInput().resizeWindow(1280, 720);
		draw(true);
		context.waitTicks(2);
		context.takeScreenshot(name);
		context.getInput().resizeWindow(320, 240);
	}

	/** Without drawing, the tests run many times faster on machines without a graphics card. */
	private void draw(boolean on) {
		context.runOnClient(mc -> {
			mc.noRender = !on;
			mc.options.guiScale().set(2);
			mc.resizeDisplay();
		});
	}

	private void waitFor(java.util.function.BooleanSupplier done, String what) {
		for (int i = 0; i < 8000; i++) {
			if (done.getAsBoolean()) {
				return;
			}
			context.waitTick();
			if (i % 400 == 399) {
				System.out.println("WAITING " + what + ": " + status() + ", " + blocks() + " blocks, player at " + context.computeOnClient(mc -> mc.player.blockPosition().toShortString()));
			}
		}
		screenshot("timeout");
		throw new AssertionError("Timeout: " + what + ". Status: " + status() + ", left " + context.computeOnClient(mc ->
			AutoBuild.builder().plan() == null ? -1 : AutoBuild.builder().plan().left()));
	}

	/** Compares every block of the plan with what the server has, not with what the client believes. */
	private void compare(SchematicPlacement placement) {
		context.waitTicks(10);
		List<Plan.Cell> cells = cells(placement);
		List<String> bad = new ArrayList<>();
		for (Plan.Cell cell : cells) {
			BlockState real = onServer(cell.pos);
			if (Fit.status(real, cell.wanted) != Fit.Status.DONE) {
				bad.add(cell.pos.toShortString() + " wanted " + cell.wanted + " but the server has " + real);
			}
		}
		if (!bad.isEmpty()) {
			screenshot("bad-" + placement.getName());
		}
		check(bad.isEmpty(), placement.getName() + ": " + String.join("\n", bad));
		check(crouched == null, "crouched for " + crouched);
		System.out.println("CHECKED " + placement.getName() + ": " + cells.size() + " blocks right on the server, client says: " + status());
	}

	private List<Plan.Cell> cells(SchematicPlacement placement) {
		return context.computeOnClient(mc -> {
			Plan plan = new Plan(placement, mc.level, Integer.MIN_VALUE);
			plan.work(Long.MAX_VALUE);
			return plan.cells;
		});
	}

	private int placedOnServer(SchematicPlacement placement) {
		return (int) cells(placement).stream().filter(cell -> onServer(cell.pos).is(cell.wanted.getBlock())).count();
	}

	private BlockState onServer(BlockPos pos) {
		return server.computeOnServer(s -> s.overworld().getBlockState(pos));
	}

	private void teleport(BlockPos pos) {
		command("tp @a " + (pos.getX() + 0.5) + " " + pos.getY() + " " + (pos.getZ() + 0.5));
		context.waitTicks(10);
	}

	private void command(String command) {
		server.runCommand(command);
	}

	private State state() {
		return context.computeOnClient(mc -> AutoBuild.builder().state());
	}

	private String status() {
		return context.computeOnClient(mc -> AutoBuild.builder().status());
	}

	private int blocks() {
		return context.computeOnClient(mc -> AutoBuild.builder().blocks());
	}
}
