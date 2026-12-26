package dev.autobuild;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.autobuild.Setting.Address;
import dev.autobuild.Setting.Bool;
import dev.autobuild.Setting.Choice;
import dev.autobuild.Setting.Material;
import dev.autobuild.Setting.Num;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** All options, kept in config/autobuild.json. */
public final class Config {
	public enum Mode {
		AUTO("Auto"), PRINTER("Printer");

		private final String text;

		Mode(String text) {
			this.text = text;
		}

		@Override
		public String toString() {
			return text;
		}
	}

	public enum Order {
		CLOSEST("Closest first"), FARTHEST("Farthest first");

		private final String text;

		Order(String text) {
			this.text = text;
		}

		@Override
		public String toString() {
			return text;
		}
	}

	public enum Food {
		OFF("Off", null), STEAK("Steak", Items.COOKED_BEEF), GOLDEN_CARROT("Golden carrots", Items.GOLDEN_CARROT);

		public final Item item;
		private final String text;

		Food(String text, Item item) {
			this.text = text;
			this.item = item;
		}

		@Override
		public String toString() {
			return text;
		}
	}

	public enum Supplies {
		OFF("Off"), GIVE("Give commands"), DONUT("DonutSMP"), HUGO("Hugo SMP");

		private final String text;

		Supplies(String text) {
			this.text = text;
		}

		@Override
		public String toString() {
			return text;
		}
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public final Choice<Mode> mode = new Choice<>("buildMode", "Build mode", Mode.AUTO,
		"Auto walks and builds upward from the layer you stand on. Printer never walks: you move, it aims and builds what is in reach.");
	public final Bool easyPlace = new Bool("easyPlace", "Easy place", false,
		"Turns pistons, observers and other blocks the right way, wherever you look. Auto Build uses it for blocks that it cannot face itself. While no build is"
			+ " running, your own clicks also take the right item and refuse blocks that do not belong there. For a turned block the player stands still for a moment,"
			+ " and the server is told another view than your camera's. An anti-cheat may notice that.");
	public final Bool withoutEasyPlace = new Bool("placeWithoutEasyPlace", "Place without Easy place", false,
		"While Easy place is off, also click directional blocks that need it, because another mod turns them. Without such a mod they end up facing the wrong way,"
			+ " and you have to break them yourself.");
	public final Bool teamwork = new Bool("teamwork", "Teamwork", false,
		"Split each layer like a pizza between you and the players close to the build. You do your slice first, then help with the rest."
			+ " Each player gets a color, which marks their blocks and their next block. The status lines show whose color it is.");
	public final Choice<Order> blockOrder = new Choice<>("blockOrder", "Block order", Order.CLOSEST,
		"Where Auto walks next. Closest first goes on with the blocks around you. Farthest first starts each layer at the far end and builds back, which is usually"
			+ " a longer way. Both build everything in reach before they walk on.");
	public final Bool alwaysShift = new Bool("alwaysShift", "Always shift", true,
		"Crouch for every placement, except for directional blocks with Placement stability. When off, it only crouches to click on chests, doors and other blocks"
			+ " that would open.");
	public final Bool holdAim = new Bool("holdAim", "Hold aim", false,
		"Keep looking the same way for a moment after placing a block that has a direction.");
	// Not "holdAimMs": older files have that one, with another meaning and another default.
	public final Num holdAimTime = Num.one("holdAimAfterMs", "Hold aim (ms)", 200, 0, 1000, 10,
		"Hold the raised facing view for this long after placing a facing block before exiting to a normal block. Default 200 ms."
			+ " Set to 0 to exit as soon as the raised return is recorded.");
	public final Bool stability = new Bool("placementStability", "Placement stability", true,
		"While Auto places a directional block, stand still and do not crouch. The click waits until you stood still for a whole tick. It only crouches there when"
			+ " the block cannot be placed otherwise, for example on a chest, which would open.");
	public final Num confirmTime = Num.one("confirmPlacedMs", "Confirm block placed (ms)", 500, 50, 5000, 50,
		"After a directional block, wait until the server has put it there, for this long plus your ping at most. If it is not there by then, it tries again."
			+ " Raise it when another mod needs longer to turn blocks.");
	public final Num placeDelay = Num.range("placeDelayTicks", "Place delay (ticks)", 4, 8, 1, 40, 1,
		"Wait between placements. A new value is picked from this range each time. 20 ticks are 1 second.");
	public final Bool directionalDelay = new Bool("directionalDelay", "Directional delay", false,
		"Use a delay of its own after blocks that turn with your view, such as pistons, observers, stairs and rails, with or without Easy place."
			+ " Slabs, logs and hoppers keep Place delay.");
	public final Num directionalTicks = Num.range("directionalDelayTicks", "Directional delay (ticks)", 8, 12, 1, 40, 1,
		"Wait after such a block, instead of Place delay. It also waits until the server has put the block there, which can take longer than a short delay.");
	public final Bool breaks = new Bool("takeBreaks", "Take breaks", true,
		"On servers, rest after a set number of placed blocks. You stay where you are and stay connected.");
	public final Num blockCount = Num.one("breakAfterBlocks", "Block count", 6400, 100, 10000, 100,
		"Blocks to place before a break.");
	public final Num breakMinutes = Num.one("breakMinutes", "Break (minutes)", 9, 1, 60, 1,
		"How long a break lasts.");
	public final Bool ghostStop = new Bool("stopOnGhostBlocks", "Stop on ghost blocks", true,
		"Pause when the server keeps undoing placed blocks, for example in a protected area.");
	public final Num ghostCount = Num.one("ghostBlockCount", "Ghost block count", 3, 1, 20, 1,
		"How many undone blocks in a row pause the build.");
	public final Num aimSpeed = Num.range("aimSpeed", "Aim speed (degrees/tick)", 12, 24, 2, 90, 1,
		"How fast the camera turns. With Flick, it does not count for directional blocks.");
	public final Bool flick = new Bool("flick", "Flick", true,
		"For directional blocks, such as pistons, the camera is there at once. When off, it turns to them at the aim speed, like to any other block.");
	public final Bool varyAim = new Bool("varyAimSpeed", "Vary aim speed", true,
		"Turn slowly at the start and end of each turn and faster in the middle.");
	public final Bool smoothCamera = new Bool("interpolationCamera", "Interpolation camera", true,
		"Turn the camera on every frame instead of 20 times a second.");
	public final Bool showNext = new Bool("showNextBlock", "Show next block", true,
		"While it builds, outline the next block through walls, with a line to it. The way there is red. With Teamwork, every player's blocks have their color.");
	public final Bool background = new Bool("background", "Background", true,
		"Keep building while the game window is in the background, instead of opening the pause menu.");
	public final Bool afk = new Bool("afkPerformance", "AFK performance", true,
		"While it builds, draw fewer frames when the window is in the background or you touched nothing for 30 seconds.");
	public final Num afkFps = Num.one("afkFpsCap", "AFK FPS cap", 15, 10, 60, 1, "Frames per second for AFK performance.");
	public final Num planTime = Num.one("planTimeMs", "Plan time (ms)", 8, 1, 50, 1,
		"Planning time per tick. Low values keep more FPS, high values plan faster.");
	public final Num inputStop = Num.one("inputStopSeconds", "Input stop (s)", 1, 0, 2, 0.1,
		"It waits while you hold a key. This is the extra wait after you let go.");
	public final Num openWait = Num.range("openInventoryMs", "Open inv. wait (ms)", 150, 250, 0, 1000, 10,
		"Wait after the inventory opens, before the first click.");
	public final Num inventorySpeed = Num.range("inventorySpeedMs", "Inventory speed (ms)", 200, 350, 0, 1000, 10,
		"Wait between clicks in the inventory.");
	public final Bool clickSwaps = new Bool("clickSwaps", "Click swaps", true,
		"Move stacks with left clicks. When off, it uses the hotbar number keys.");
	public final Num hotbarDelay = Num.range("hotbarDelayMs", "Hotbar delay (ms)", 100, 200, 0, 1000, 10,
		"Wait when changing hotbar slot: half before the change and half after.");
	public final Bool sprint = new Bool("justSprint", "Just Sprint", true,
		"Prefer faster ground travel while preserving precise placement, edge control and safe stopping. Jumping is controlled separately by Jump.");
	public final Bool jump = new Bool("jump", "Jump", true,
		"Allow checked gap jumps, obstacle climbs and upward support building. Disable for walking and bridge routes; swimming remains available."
			+ " An active jump finishes before replanning.");
	public final Bool speedPotion = new Bool("speedPotion", "Speed potion", false,
		"Drink a speed potion from your inventory when you have no speed effect.");
	public final Num eagleLead = Num.range("eagleLeadMs", "Eagle lead (ms)", 200, 400, 0, 500, 10,
		"How early to crouch when walking towards an edge.");
	public final Bool offhandTotem = new Bool("offhandTotem", "Offhand totem", false,
		"Keep a totem of undying in your off hand when you have one.");
	public final Choice<Food> autoEat = new Choice<>("autoEat", "Auto eat", Food.OFF,
		"Eat this when hungry. When you have none, it buys a stack with /ah and pays with your in-game money."
			+ " With Give commands, and in single player, it uses /give.");
	public final Choice<Supplies> supplies = new Choice<>("supplies", "Supplies", Supplies.OFF,
		"Get missing blocks. Give commands uses /give, for food too. So does single player, whatever you pick here. DonutSMP and Hugo SMP buy with /ah and pay with your in-game money."
			+ " Use orders collects completed supplies before /ah. It only gets what the blocks near you on the current layer need, in whole stacks.");
	public final Bool smartInventory = new Bool("smartInventory", "Smart inventory", true,
		"Enable rapid Donut buys and compatible Sell gathering: keeps /ah open and buys until everything for the blocks around you is there.");
	public final Bool sell = new Bool("useSell", "Use /sell", false,
		"When the inventory needs space, open /sell, put in whole stacks that the build does not need, such as empty buckets, and press the green glass pane."
			+ " THIS CANNOT BE UNDONE. Tools, armor, food, potions, valuables and named or enchanted items stay.");
	public final Bool useOrders = new Bool("useOrders", "Use orders", true,
		"Use /order: remember Your Orders and collect existing supplies before /ah. Takes whole stacks until nothing is missing."
			+ " Exhausted orders are skipped until the next build.");
	public final Num orderWait = Num.one("orderWaitSeconds", "Order wait (s)", 10, 3, 60, 1,
		"How long to wait for the Orders pages. It tries /order once more after this time, then uses /ah."
			+ " Also the longest wait for the Orders page that comes back after closing the list.");
	public final Bool orderDelay = new Bool("orderDelay", "Order delay", true,
		"Wait a moment on each Orders page before clicking, instead of going straight to your order.");
	public final Num orderDelayTime = Num.range("orderDelayMs", "Order delay (ms)", 500, 1000, 0, 5000, 50,
		"How long it waits on each of these pages: Orders, Your Orders, Edit Order and Collect Items. A new value is picked from this range each time.");
	public final Bool nextPage = new Bool("nextPage", "Next page", true,
		"When there is nothing to buy on a page of /ah, click the arrow at the bottom right and look at the next page, up to 10 pages."
			+ " When off, it only looks at the first page.");
	public final Num priceLimit = Num.one("priceLimit", "Price limit", 2, 1, 10, 0.1,
		"Price increase max: compares with the cheapest matching item on /ah. If one costs 1k, 2 allows up to 128k for a stack of 64.");
	public final Num buyLimit = Num.one("buyLimit", "Buy limit", 1_000_000, 1_000, 10_000_000, 1_000,
		"Max buy: only buy listings below this price tag.");
	public final Bool blockFamily = new Bool("blockFamily", "Block family", false,
		"When a block is above the buy limit, search its family instead: gray concrete can use /ah concrete for a cheaper color."
			+ " The build then gets blocks of another color.");
	public final Bool useHome = new Bool("useHome", "Use home", false,
		"Save safe layer checkpoints and return to them. DonutSMP and Hugo SMP use /delhome, /sethome and /home: this REPLACES your home in the slot below."
			+ " Give commands remembers coordinates and returns with /tp. Needs Supplies.");
	public final Num homeSlot = Num.one("homeSlot", "Home slot", 1, 1, 10, 1, "The home that Use home replaces.");
	public final Bool useBackup = new Bool("useBackupHome", "Use backup home", false,
		"Keep a second checkpoint on a wide, dry platform of each layer. This REPLACES the home with the number below. Used when the main home fails,"
			+ " when returning does not help, or when you suffocate.");
	public final Num backupSlot = Num.one("backupHomeNumber", "Backup home number", 2, 1, 10, 1, "The home that Use backup home replaces. Must not be the home slot.");
	public final Bool layerFailsafe = new Bool("layerFailsafe", "Layer failsafe", true,
		"Return home when your feet drop below the working layer by the offset below, also in water. Needs Use home.");
	public final Num layerFall = Num.one("layerFallY", "Layer fall Y", -2, -10, -2, 1, "How far below the working layer counts as fallen.");
	public final Material support = new Material("support", "Support",
		"Place this block below floating parts and sand, and to climb or cross holes when there is no other way. Supports stay: you remove them yourself."
			+ " To save blocks it may also drop up to 6 blocks (1.5 hearts).");
	public final Address webhook = new Address("webhook", "Webhook",
		"Discord webhook that gets the messages of AutoBuild, without coordinates. Keep it secret. It is saved as plain text in autobuild.json.");
	public final Bool debug = new Bool("debug", "Debug", false, "Write commands, menus and prices to the game log.");
	public final Num commandDelay = Num.range("commandDelaySeconds", "Command delay (s)", 1, 2, 0.5, 5, 0.1,
		"Time to type a whole command.");

	public final List<Setting> all = List.of(mode, easyPlace, withoutEasyPlace, teamwork, blockOrder, alwaysShift, holdAim, holdAimTime, stability, confirmTime, placeDelay, directionalDelay,
		directionalTicks, breaks, blockCount, breakMinutes, ghostStop, ghostCount, aimSpeed, flick, varyAim, smoothCamera, showNext, background, afk, afkFps, planTime, inputStop, openWait,
		inventorySpeed, clickSwaps, hotbarDelay, speedPotion, sprint, jump, eagleLead, offhandTotem, autoEat, supplies, smartInventory, sell, useOrders,
		orderWait, orderDelay, orderDelayTime, nextPage, priceLimit, buyLimit, blockFamily, useHome, homeSlot, useBackup, backupSlot, layerFailsafe, layerFall, support, webhook, debug,
		commandDelay);
	/** The name of each group of options, by the first one in it, which has to show always. */
	public final Map<Setting, String> headings = Map.of(mode, "Building", aimSpeed, "Camera", background, "Performance", openWait, "Inventory", speedPotion, "Player",
		supplies, "Supplies and homes", support, "More");
	/** Servers where the player confirmed that automatic building is allowed. */
	public final Set<String> allowedServers = new TreeSet<>();

	private final Path file;

	public Config(Path file) {
		this.file = file;
	}

	/** False for an option that does nothing at the moment, because the one it belongs to is off. */
	public boolean isShown(Setting setting) {
		boolean anySupplies = supplies.get() != Supplies.OFF;
		boolean server = anySupplies && supplies.get() != Supplies.GIVE;
		boolean auction = server || !anySupplies && autoEat.get() != Food.OFF;
		boolean homes = anySupplies && useHome.get();
		if (setting == withoutEasyPlace) {
			return !easyPlace.get();
		} else if (setting == holdAimTime) {
			return holdAim.get();
		} else if (setting == directionalTicks) {
			return directionalDelay.get();
		} else if (setting == blockCount || setting == breakMinutes) {
			return breaks.get();
		} else if (setting == ghostCount) {
			return ghostStop.get();
		} else if (setting == afkFps) {
			return afk.get();
		} else if (setting == smartInventory) {
			return anySupplies;
		} else if (setting == sell) {
			return anySupplies || auction;
		} else if (setting == useOrders || setting == blockFamily) {
			return server;
		} else if (setting == orderWait || setting == orderDelay) {
			return server && useOrders.get();
		} else if (setting == orderDelayTime) {
			return server && useOrders.get() && orderDelay.get();
		} else if (setting == nextPage || setting == priceLimit || setting == buyLimit) {
			return auction;
		} else if (setting == useHome) {
			return anySupplies;
		} else if (setting == useBackup || setting == layerFailsafe) {
			return homes;
		} else if (setting == homeSlot) {
			// Give commands goes back with /tp and has no numbered homes.
			return homes && server;
		} else if (setting == backupSlot) {
			return homes && server && useBackup.get();
		} else if (setting == layerFall) {
			return homes && layerFailsafe.get();
		} else if (setting == commandDelay) {
			return anySupplies || auction;
		}
		return true;
	}

	/** A broken value keeps its default. A file that is not JSON is set aside, so a save cannot destroy it. */
	public void load() {
		if (!Files.exists(file)) {
			return;
		}
		JsonObject json;
		try {
			json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		} catch (IOException | RuntimeException e) {
			AutoBuild.LOG.error("Cannot read {}. Using the default settings.", file, e);
			try {
				Files.move(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException moveError) {
				AutoBuild.LOG.error("Cannot set {} aside", file, moveError);
			}
			return;
		}
		for (Setting setting : all) {
			JsonElement value = json.get(setting.key);
			if (value != null) {
				try {
					setting.load(value);
				} catch (RuntimeException e) {
					setting.reset();
					AutoBuild.LOG.warn("Bad value for {} in {}. Using {}.", setting.key, file, setting.text());
				}
			}
		}
		if (json.get("allowedServers") instanceof JsonArray servers) {
			for (JsonElement server : servers) {
				if (server.isJsonPrimitive()) {
					allowedServers.add(server.getAsString());
				}
			}
		}
	}

	public void save() {
		JsonObject json = new JsonObject();
		all.forEach(setting -> json.add(setting.key, setting.save()));
		json.add("allowedServers", GSON.toJsonTree(allowedServers));
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, GSON.toJson(json));
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			AutoBuild.LOG.error("Cannot save {}", file, e);
		}
	}
}
