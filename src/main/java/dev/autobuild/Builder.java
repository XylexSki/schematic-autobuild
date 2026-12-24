package dev.autobuild;

import dev.autobuild.Clicks.Click;
import dev.autobuild.Config.Mode;
import dev.autobuild.Config.Supplies;
import dev.autobuild.Fit.Status;
import dev.autobuild.Plan.Cell;
import dev.autobuild.Plan.Layer;
import dev.autobuild.Targets.Stand;
import dev.autobuild.Targets.Target;
import dev.autobuild.gui.AskScreen;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Runs one build from start to finish. Everything happens on the client tick, through normal player actions. */
public final class Builder {
	public enum State {
		OFF, RUNNING, PAUSED
	}

	private record Placed(Cell cell, BlockState before, int due, boolean facing) {
	}

	/** What the server knows about the player. */
	private record Sample(Vec3 feet, double eye, boolean sneak) {
	}

	public static final String OVERLAP = "You are inside multiple overlapping schematics, and the mod can't tell which one to build."
		+ " Move into one schematic area and try again.";
	private static final int RETRY_TICKS = 40;
	private static final int SETTLE_TICKS = 6;
	private static final int JOB_TICKS = 100;
	private static final int REFUSALS_PER_BLOCK = 3;
	private static final int MISSES_PER_BLOCK = 8;
	private static final int SPEED_WINDOW = 100;
	/** The server has to know the view before the click. Pistons and observers use the head rotation, which it updates one tick later. */
	static final int FACING_TICKS = 4;
	/** Leaves room for a whole golden carrot. */
	private static final int HUNGRY = 14;
	/** Long enough for the server to answer, so it does not drink a second potion. */
	private static final int EAT_AGAIN_TICKS = 40;
	private static final int CANNOT_EAT_TICKS = 200;
	/** Without a key or the mouse for this long, nobody is watching. */
	private static final int AFK_MS = 30_000;
	/** The outline stays this long while the next block is being picked, or it would blink after every block. */
	private static final int NEXT_TICKS = 10;
	/** It gets the materials for blocks this much farther away than the nearest one, in one go. That is about five stacks at most. */
	private static final int AROUND = 10;
	private static final int NEWS_TICKS = 200;
	private static final int NEXT_COLOR = 0xFFFFFFFF;
	private static final int WAY_COLOR = 0xFFFF3B3B;
	/** How often it looks again whose blocks are left. */
	private static final int MARK_TICKS = 10;
	private static final int MARK_RANGE = 24;
	private static final int MOST_MARKS = 400;

	private final Minecraft mc = Minecraft.getInstance();
	private final Config config;
	private final Random random;
	private final Keys keys = new Keys();
	private final Aim aim;
	private final Walker walker;
	private final Stock stock;
	private final Menus menus;
	private final Supplier supplier;
	private final Homes homes;
	private final EasyPlace easyPlace;

	private State state = State.OFF;
	private String status = "";
	private boolean problem;
	private int tick;
	private int hideAt;
	/** What just happened, for the line above the status. */
	private String news = "";
	private boolean badNews;
	private int newsUntil;
	private ClientLevel level;
	private Plan plan;
	/** Where the build starts, counted from the origin of the placement, which the player may still move. */
	private int startY;
	/** The supports for this plan are already part of it. */
	private boolean supported;
	private Targets targets;
	private Target job;
	/** The last job that easy place took over. */
	private Target turned;
	/** The layer that has no spot on top of it. */
	private Layer noClimb;
	private int jobEnds;
	private int clickAt;
	/** The block with the outline. */
	private Cell next;
	private int nextUntil;
	/** The closest blocks of this layer that are left, while others build along. */
	private List<Cell> marks = List.of();
	private int marksUntil;
	/** The block that probably comes next for each of the others. */
	private final Map<AbstractClientPlayer, Cell> theirs = new HashMap<>();
	/** Hold aim: until then, only the next block with a direction may turn the camera. */
	private int viewUntil;
	private int holdUntil;
	private int retryAt;
	private int breakUntil;
	private int nextBreak;
	private final List<Placed> placed = new ArrayList<>();
	/** The server has handled all clicks up to this one. */
	private int answered;
	private final Deque<Integer> recent = new ArrayDeque<>();
	private int blocks;
	private int blocksAtRetry;
	private int activeTicks;
	private int undone;
	private int eatAt;
	private boolean eating;
	/** The last tick with solid ground below the feet, or null. */
	private Sample steady;
	private boolean capped;
	/** The layer that is being built, for the layer failsafe. */
	private Layer working;

	public Builder(Config config, Random random) {
		this.config = config;
		this.random = random;
		aim = new Aim(config, random);
		walker = new Walker(config, random, keys, aim);
		stock = new Stock(config, random);
		menus = new Menus(config, random);
		Typing typing = new Typing(config, random);
		supplier = new Supplier(config, random, menus, typing, this::tell, (from, to, count) -> plan.swap(from, Block.byItem(to), count, nearest(mc.player)));
		homes = new Homes(config, typing);
		easyPlace = new EasyPlace(config, keys, stock, () -> isAllowed(() -> { }));
	}

	static int ticks(double ms) {
		return (int) Math.round(ms / 50);
	}

	// ---- what the player can do ----

	/** Start, pause or resume. */
	public void toggle() {
		switch (state) {
			case OFF -> start();
			case RUNNING -> pause("Press " + AutoBuild.toggleKey() + " to resume", false);
			case PAUSED -> resume();
		}
	}

	public void start() {
		if (mc.player == null || state != State.OFF) {
			return;
		}
		if (!isAllowed(this::start)) {
			return;
		}
		level = mc.level;
		plan = null;
		blocks = 0;
		blocksAtRetry = 0;
		activeTicks = 0;
		undone = 0;
		breakUntil = 0;
		nextBreak = config.blockCount.asInt();
		retryAt = 0;
		marksUntil = 0;
		recent.clear();
		answered = 0;
		eatAt = 0;
		newsUntil = 0;
		supplier.reset();
		homes.reset();
		menus.closeAll();
		easyPlace.stop();
		state = State.RUNNING;
		say("Planning", false);
	}

	/** False when the player first has to confirm that this server allows it. Runs then after a yes. */
	private boolean isAllowed(Runnable then) {
		String server = server();
		if (server == null || config.allowedServers.contains(server)) {
			return true;
		}
		mc.setScreen(new AskScreen("Does this server allow automatic building?", "AutoBuild walks and places blocks for you. It can also eat, buy, sell"
			+ " and use homes if you turn that on. Many servers forbid that and may ban you for it. Only continue if the rules of " + server + " clearly allow it, or you have permission."
			+ " AutoBuild does not hide itself.", "It is allowed", yes -> {
				mc.setScreen(null);
				if (yes) {
					config.allowedServers.add(server);
					config.save();
					then.run();
				}
			}));
		return false;
	}

	public void pause(String reason, boolean isProblem) {
		if (state == State.RUNNING) {
			letGo();
			state = State.PAUSED;
			say("Paused: " + reason, isProblem);
		}
	}

	public void resume() {
		if (state == State.PAUSED) {
			easyPlace.stop();
			state = State.RUNNING;
			undone = 0;
			retryAt = 0;
			supplier.retry();
			menus.closeAll();
			if (plan != null) {
				plan.unblockAll();
				plan.cells.forEach(cell -> cell.helped = 0);
			}
			say("Building", false);
			if (plan != null && Plan.placementsAt(mc.player.blockPosition()).contains(plan.placement)) {
				startY = layerBelow(mc.player, plan.placement);
				// shortcut: a new plan forgets which cheaper blocks Block family bought, carry Plan.swap over if that costs players money.
				if (plan.layerAt(plan.placement.getOrigin().getY() + startY) != plan.firstLayer && makePlan(plan.placement)) {
					tell("Auto Build goes on from layer " + plan.firstLayer + " of " + plan.layerCount, false);
				}
			}
		}
	}

	public void cancel(String reason) {
		if (state != State.OFF) {
			end(reason, false);
		}
	}

	private void end(String message, boolean isProblem) {
		letGo();
		state = State.OFF;
		plan = null;
		targets = null;
		level = null;
		marks = List.of();
		theirs.clear();
		say(message, isProblem);
		hideAt = tick + 200;
	}

	private void letGo() {
		easyPlace.cancel();
		keys.release();
		aim.stop();
		walker.stop();
		stock.cancel();
		supplier.stop();
		homes.stop();
		menus.stop();
		eating = false;
		placed.clear();
		job = null;
		if (targets != null) {
			targets.reset();
		}
	}

	/** The address to ask about, or null in the player's own world. */
	private String server() {
		if (mc.hasSingleplayerServer()) {
			return null;
		}
		return mc.getCurrentServer() == null ? "this server" : mc.getCurrentServer().ip;
	}

	// ---- what the screen shows ----

	public State state() {
		return state;
	}

	public String status() {
		return status;
	}

	public boolean isProblem() {
		return problem;
	}

	public boolean isVisible() {
		return state != State.OFF || tick < hideAt;
	}

	public Plan plan() {
		return plan;
	}

	public int blocks() {
		return blocks;
	}

	public int activeSeconds() {
		return activeTicks / 20;
	}

	public double blocksPerSecond() {
		return recent.size() * 20.0 / Math.max(20, Math.min(SPEED_WINDOW, activeTicks));
	}

	/** Items that the unfinished blocks need and the inventory lacks, biggest first. */
	public List<ItemStack> missing() {
		if (plan == null || mc.player == null || mc.player.hasInfiniteMaterials()) {
			return List.of();
		}
		List<ItemStack> missing = new ArrayList<>();
		plan.needed.reference2IntEntrySet().forEach(entry -> {
			int lack = entry.getIntValue() - Stock.count(mc.player, entry.getKey());
			if (lack > 0) {
				missing.add(new ItemStack(entry.getKey(), lack));
			}
		});
		missing.sort(Comparator.comparingInt(ItemStack::getCount).reversed());
		return missing;
	}

	/** Null while nobody else builds along. */
	Team team() {
		Team team = plan == null || mc.player == null ? null : Team.of(mc.player, config, plan);
		return team == null || team.isAlone() ? null : team;
	}

	/** Empty when nothing happened lately. */
	public String news() {
		return tick < newsUntil ? news : "";
	}

	public boolean isBadNews() {
		return badNews;
	}

	private void say(String message, boolean isProblem) {
		if (isProblem && !message.equals(status)) {
			post(message);
		}
		status = message;
		problem = isProblem;
	}

	private void tell(String message, boolean isProblem) {
		if (post(message)) {
			news = message;
			badNews = isProblem;
			newsUntil = tick + NEWS_TICKS;
		}
	}

	/** Sends it to the webhook, and to chat only when it is too long for its line on the screen. True when the line has room for it. */
	private boolean post(String message) {
		Webhook.send(config.webhook.get(), message);
		boolean fits = Hud.fits(message);
		if (!fits && mc.player != null) {
			mc.player.displayClientMessage(Component.literal("[AutoBuild] ").withStyle(ChatFormatting.GOLD)
				.append(Component.literal(message).withStyle(ChatFormatting.RED)), false);
		}
		return fits;
	}

	// ---- the tick ----

	/** Between two ticks. */
	public void frame() {
		if (state == State.RUNNING && mc.player != null) {
			aim.frame(mc.player, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
		}
	}

	/** The game is about to click hit for the player. True when it must not, because easy place does it or refuses it. */
	public boolean takesClick(BlockHitResult hit) {
		return state != State.RUNNING && easyPlace.takes(mc.player, hit);
	}

	/** Send lets the game tell the server where the player is and looks. */
	public void sendView(LocalPlayer player, Runnable send) {
		easyPlace.sendView(player, send);
	}

	/** The server has handled the player's clicks up to this number. */
	public void answered(int sequence) {
		answered = sequence;
		easyPlace.answered(sequence);
	}

	/** The server moved or turned the player. The game has replied with the view of the camera, but does not note that down. */
	public void corrected(boolean turns) {
		mc.player.yRotLast = mc.player.getYRot();
		mc.player.xRotLast = mc.player.getXRot();
		easyPlace.cancel();
		if (turns) {
			// Goes on from the new view.
			aim.stop();
		}
	}

	public void tick() {
		tick++;
		saveFrames();
		if (mc.isPaused()) {
			return;
		}
		if (mc.player == null) {
			easyPlace.stop();
		} else {
			easyPlace.tick(mc.player);
		}
		if (state == State.OFF) {
			return;
		}
		if (mc.level != level || mc.player == null) {
			end("Stopped: you left the world", false);
			return;
		}
		if (state == State.RUNNING) {
			try {
				run(mc.player);
				draw(mc.player);
			} catch (RuntimeException e) {
				AutoBuild.LOG.error("The build stopped because of a bug", e);
				end("Stopped: internal error, see the game log", true);
			}
		}
	}

	/**
	 * Outlines the next block, with a line from the player's feet to it and the way there in red, all through walls. In a team, all of
	 * it has the color of the player instead. Only works inside a tick.
	 */
	private void draw(LocalPlayer player) {
		if (state != State.RUNNING || !config.showNext.get() || mc.options.hideGui) {
			return;
		}
		Team team = team();
		if (team != null) {
			drawTeam(player, team);
		}
		int color = team == null ? NEXT_COLOR : team.color(player);
		List<Vec3> way = walker.way();
		if (job != null || !way.isEmpty()) {
			next = job != null ? job.cell() : targets.farCell();
			nextUntil = tick + NEXT_TICKS;
		}
		if (next == null || tick > nextUntil) {
			return;
		}
		Vec3 feet = player.position().add(0, 0.1, 0);
		Vec3 last = feet;
		for (Vec3 spot : way) {
			Vec3 to = spot.add(0, 0.1, 0);
			Gizmos.line(last, to, team == null ? WAY_COLOR : color, 3).setAlwaysOnTop();
			last = to;
		}
		drawNext(feet, next, color);
	}

	private static void drawNext(Vec3 feet, Cell cell, int color) {
		Gizmos.line(feet, Vec3.atCenterOf(cell.pos), color, 2).setAlwaysOnTop();
		Gizmos.cuboid(new AABB(cell.pos).inflate(0.01), GizmoStyle.strokeAndFill(color, 2, ARGB.color(0x40, color))).setAlwaysOnTop();
	}

	/** Paints the blocks that are left on this layer in the color of the player whose part they are in, and outlines the next one of each. */
	private void drawTeam(LocalPlayer player, Team team) {
		if (tick >= marksUntil) {
			marksUntil = tick + MARK_TICKS;
			Layer layer = plan.lowestOpen();
			List<Cell> cells = layer == null ? List.of() : layer.cells;
			marks = cells.stream().filter(cell -> cell.isOpen() && cell.pos.closerToCenterThan(player.position(), MARK_RANGE))
				.sorted(Comparator.comparingDouble(cell -> cell.pos.distToCenterSqr(player.position()))).limit(MOST_MARKS).toList();
			theirs.clear();
			for (AbstractClientPlayer mate : team.players()) {
				Cell cell = mate == player ? null : nextOf(mate, team, cells);
				if (cell != null) {
					theirs.put(mate, cell);
				}
			}
		}
		for (Cell cell : marks) {
			if (cell.isOpen()) {
				int color = team.color(team.owner(cell.pos));
				// A bit bigger than the block that Litematica shows there, which would hide it.
				Gizmos.cuboid(new AABB(cell.pos).inflate(0.01), GizmoStyle.strokeAndFill(color, 1.5F, ARGB.color(0x60, color)));
			}
		}
		theirs.forEach((mate, cell) -> {
			if (cell.isOpen() && team.players().contains(mate)) {
				drawNext(mate.position().add(0, 0.1, 0), cell, team.color(mate));
			}
		});
	}

	/** Nothing tells this mod what the others do. Theirs would start with the closest block in their part, and so does this guess. */
	private static Cell nextOf(AbstractClientPlayer mate, Team team, List<Cell> cells) {
		Cell next = null;
		double least = Double.MAX_VALUE;
		for (Cell cell : cells) {
			double away = cell.pos.distToCenterSqr(mate.position());
			if (cell.isOpen() && away < least && team.owner(cell.pos) == mate) {
				next = cell;
				least = away;
			}
		}
		return next;
	}

	/** AFK performance: draws fewer frames while the build runs and the player is away. */
	private void saveFrames() {
		var limit = mc.getFramerateLimitTracker();
		boolean away = state == State.RUNNING && config.afk.get() && (!mc.isWindowActive() || Util.getMillis() - limit.latestInputTime > AFK_MS);
		if (away || capped) {
			int normal = mc.options.framerateLimit().get();
			limit.setFramerateLimit(away ? Math.min(normal, config.afkFps.asInt()) : normal);
		}
		capped = away;
	}

	/** Whether the build goes on without the pause menu when the window loses the focus. */
	public boolean runsInBackground() {
		return state == State.RUNNING && config.background.get();
	}

	private void run(LocalPlayer player) {
		aim.begin(player);
		if (!player.isAlive()) {
			pause("You died. Go back to the build and press " + AutoBuild.toggleKey(), true);
			return;
		}
		if (player.isSpectator() || !player.mayBuild()) {
			pause("You cannot place blocks in this game mode", true);
			return;
		}
		if (walker.isJumping(player)) {
			// Whatever else is due has to wait for the landing.
			walker.tick(player);
			return;
		}
		if (Configs.Generic.EASY_PLACE_MODE.getBooleanValue()) {
			pause("Turn off Easy Place in Litematica first. It changes what a click does", true);
			return;
		}
		if (plan == null && !findPlan(player)) {
			return;
		}
		if (plan.isGone()) {
			end("Stopped: the schematic was removed or disabled", true);
			return;
		}
		if (plan.isChanged()) {
			letGo();
			makePlan(plan.placement);
			return;
		}
		activeTicks++;
		plan.work(System.nanoTime() + budget() / 2);
		confirm();
		while (!recent.isEmpty() && recent.getFirst() < activeTicks - SPEED_WINDOW) {
			recent.removeFirst();
		}
		if (state != State.RUNNING) {
			return;
		}
		if (supplier.isLate()) {
			menus.closeAll();
		}
		if (!supplier.isBusy() && menus.tick()) {
			say("Closing menus", false);
			return;
		}
		if (isWaiting(player)) {
			return;
		}
		if (working != null && !supplier.isBusy() && !homes.isReturning() && homes.check(player, working.y, blocks)) {
			hold("Going home");
		}
		if (homes.isReturning()) {
			if (!homes.goBack(player)) {
				pause("No home brought you back. Go back to the build and press " + AutoBuild.toggleKey(), true);
			}
			return;
		}
		if (supplier.isDone() && !(config.smartInventory.get() && Supplier.freeSlots(player) > 0
			&& buy(player, around(player, walks(player) ? plan.lowestOpen() : null)))) {
			supplier.close();
		}
		if (supplier.tick(player)) {
			say(supplier.status(), false);
			return;
		}
		if (!plan.isReady()) {
			say("Planning", false);
			return;
		}
		if (!supported) {
			supported = true;
			addSupports();
		}
		build(player, System.nanoTime() + budget() / 2);
	}

	private long budget() {
		return config.planTime.asInt() * 1_000_000L;
	}

	private boolean findPlan(LocalPlayer player) {
		if (tick < retryAt) {
			say("Paused: Stand inside an enabled schematic placement first | Retry in " + secondsTo(retryAt) + "s", false);
			return false;
		}
		List<SchematicPlacement> here = Plan.placementsAt(player.blockPosition());
		if (here.size() > 1) {
			end("Auto Build failed: " + OVERLAP, true);
			return false;
		}
		if (here.isEmpty()) {
			retryAt = tick + RETRY_TICKS;
			return findPlan(player);
		}
		startY = layerBelow(player, here.getFirst());
		if (!makePlan(here.getFirst())) {
			return false;
		}
		tell("Auto Build started: " + plan.placement.getName() + ", from layer " + plan.firstLayer + " of " + plan.layerCount, false);
		return true;
	}

	/** The layer the player stands on, also in the middle of a jump, counted from the origin. Printer mode builds what is in reach, on every layer. */
	private int layerBelow(LocalPlayer player, SchematicPlacement placement) {
		if (config.mode.get() == Mode.PRINTER) {
			return Integer.MIN_VALUE / 2;
		}
		BlockPos pos = player.getOnPos();
		while (pos.getY() > level.getMinY() && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getFluidState(pos).isEmpty()) {
			pos = pos.below();
		}
		return pos.getY() - placement.getOrigin().getY();
	}

	private boolean makePlan(SchematicPlacement placement) {
		working = null;
		try {
			plan = new Plan(placement, level, placement.getOrigin().getY() + startY);
			supported = false;
			targets = new Targets(config, plan, cell -> cell.status == Status.CLICK || stock.has(mc.player, cell.item));
			say("Planning", false);
			return true;
		} catch (IllegalStateException e) {
			end("Auto Build failed: " + e.getMessage(), true);
			return false;
		}
	}

	private int secondsTo(int then) {
		return Math.max(1, (then - tick + 19) / 20);
	}

	/** Things that hold the build for a while. It goes on by itself. */
	private boolean isWaiting(LocalPlayer player) {
		if (stock.ownsScreen() || supplier.ownsScreen() || mc.screen == null) {
			if (keys.playerIsBusy(config.mode.get() == Mode.PRINTER)) {
				holdUntil = tick + (int) Math.round(config.inputStop.lo() * 20) + 1;
			}
			if (tick < holdUntil) {
				return hold("Waiting for your input to stop");
			}
		} else if (mc.screen instanceof AbstractSignEditScreen && !placed.isEmpty()) {
			// The server opens the editor for every placed sign.
			mc.screen.onClose();
		} else {
			return hold("Waiting for you to close the menu");
		}
		if (player.isPassenger() || player.isSleeping() || player.isFallFlying()) {
			return hold("Paused: Get up or land first");
		}
		if (tick < breakUntil && !supplier.isBusy()) {
			int seconds = secondsTo(breakUntil);
			return hold(String.format("Taking a break | %d:%02d left", seconds / 60, seconds % 60));
		}
		return false;
	}

	private boolean hold(String message) {
		easyPlace.cancel();
		keys.release();
		aim.stop();
		walker.stop();
		stock.cancel();
		eating = false;
		job = null;
		targets.reset();
		say(message, false);
		return true;
	}

	private void build(LocalPlayer player, long deadline) {
		Sample now = player.onGround() ? new Sample(player.position(), player.getEyeY(), player.getLastSentInput().shift()) : null;
		boolean still = now != null && now.equals(steady);
		steady = now;
		if (easyPlace.isBusy() || placed.stream().anyMatch(Placed::facing)) {
			// Any step, turn or other item now could spoil the block, also for another mod that places it some ticks after the click.
			return;
		}
		if (stock.tick()) {
			return;
		}
		if (job == null && config.offhandTotem.get() && tick % 20 == 0 && stock.refillTotem(player)) {
			return;
		}
		if (walker.tick(player)) {
			return;
		}
		if (job != null) {
			work(player, still);
			return;
		}
		if (eat(player)) {
			return;
		}
		boolean auto = walks(player);
		Layer layer = plan.lowestOpen();
		if (layer == null) {
			finishOrRetry(player, deadline);
			return;
		}
		working = auto ? layer : null;
		if (auto) {
			// Stay crouched between two blocks.
			keys.walk(false, false, mc.options.keyShift.isDown());
			if (!player.onGround() && player.isInWater()) {
				walk(player, layer, false, deadline);
				return;
			}
			if (!player.onGround() || player.getDeltaMovement().horizontalDistance() > 0.03) {
				return;
			}
			if (placed.isEmpty() && homes.save(player, plan, layer.y)) {
				say("Saving a home", false);
				return;
			}
		}
		if (auto && noClimb != layer && !Targets.isOnTop(player.getY(), layer) && plan.isAnyOpenAbove(layer)) {
			// Get on top now: once this layer is finished, the step up would be too high.
			walk(player, layer, true, deadline);
			return;
		}
		if (auto && targets.needsStart(player, layer)) {
			// First into the middle of the blocks around, instead of placing the few that are in reach from here.
			walk(player, layer, false, deadline);
			return;
		}
		job = targets.near(player, auto ? layer : null, tick, deadline);
		if (job != null) {
			jobEnds = Math.max(tick, viewUntil) + JOB_TICKS;
			say("Building", false);
			work(player, still);
		} else if (targets.isNearDone()) {
			if (auto) {
				walk(player, layer, false, deadline);
			} else {
				keys.release();
				targets.reset();
				if (!waitForItems(null)) {
					say(config.mode.get() == Mode.AUTO ? "Paused: Stop flying, or use Printer mode" : "Nothing to place in reach. Move closer", false);
				}
			}
		}
	}

	/** Drinks speed potions, eats when hungry, and buys food when there is none. Returns true while that keeps the player busy. */
	private boolean eat(LocalPlayer player) {
		if (player.hasInfiniteMaterials()) {
			return false;
		}
		if (eating) {
			if (player.isUsingItem()) {
				return true;
			}
			eating = false;
			keys.use(false);
			eatAt = tick + EAT_AGAIN_TICKS;
		}
		if (config.speedPotion.get() && tick >= eatAt && !player.hasEffect(MobEffects.SPEED) && Stock.find(player, Builder::isSpeedPotion) >= 0) {
			return use(player, Items.POTION, Builder::isSpeedPotion, "Drinking a speed potion");
		}
		Item food = config.autoEat.get().item;
		if (food == null) {
			return false;
		}
		if (!stock.has(player, food)) {
			return supplier.start(player, food, 1, 1, plan, true);
		}
		return player.getFoodData().getFoodLevel() <= HUNGRY && tick >= eatAt && use(player, food, stack -> stack.is(food), "Eating");
	}

	private static boolean isSpeedPotion(ItemStack stack) {
		PotionContents potion = stack.get(DataComponents.POTION_CONTENTS);
		return stack.is(Items.POTION) && potion != null && StreamSupport.stream(potion.getAllEffects().spliterator(), false).anyMatch(effect -> effect.is(MobEffects.SPEED));
	}

	private boolean use(LocalPlayer player, Item item, Predicate<ItemStack> fits, String message) {
		if (stock.hold(player, item, fits)) {
			say(message, false);
			// The key has to stay down, or the game stops eating.
			keys.use(true);
			mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
			eating = player.isUsingItem();
			if (!eating) {
				keys.use(false);
				eatAt = tick + CANNOT_EAT_TICKS;
			}
		}
		return true;
	}

	private void walk(LocalPlayer player, Layer layer, boolean onTop, long deadline) {
		if (tick < viewUntil || !placed.isEmpty() || waitForItems(layer)) {
			// What was just placed may open or close a way.
			return;
		}
		Stand stand = targets.far(player, layer, onTop, tick, deadline);
		if (stand != null) {
			say("Walking to the next block", false);
			targets.reset();
			walker.start(stand.path(), stand.feet());
		} else if (targets.isFarDone()) {
			targets.reset();
			noClimb = onTop ? layer : noClimb;
		}
	}

	/** True when it has no items for the blocks around the player and gets some, or has none for the whole layer. Null is every layer. */
	private boolean waitForItems(Layer layer) {
		if (tick < retryAt) {
			say(status.replaceFirst("Retry in \\d+s", "Retry in " + secondsTo(retryAt) + "s"), false);
			return true;
		}
		List<Cell> open = open(layer);
		List<Cell> around = around(mc.player, layer);
		if (open.isEmpty() || around.stream().anyMatch(cell -> cell.status == Status.CLICK || stock.has(mc.player, cell.item))) {
			return false;
		}
		if (buy(mc.player, around)) {
			return true;
		}
		retryAt = tick + RETRY_TICKS;
		String items = lack(mc.player, open).entrySet().stream().sorted(Map.Entry.<Item, Integer>comparingByValue().reversed()).limit(3)
			.map(entry -> entry.getValue() + " " + new ItemStack(entry.getKey()).getItemName().getString()).collect(Collectors.joining(", "));
		say("Paused: Missing " + items + (supplier.problem().isEmpty() ? "" : " | " + supplier.problem()) + " | Retry in " + secondsTo(retryAt) + "s", false);
		return true;
	}

	private List<Cell> open(Layer layer) {
		return (layer == null ? plan.cells : layer.cells).stream().filter(Cell::isOpen).toList();
	}

	/** The open blocks near the player that it has or can get the items for, nearest first. So it neither walks far nor buys for later. */
	private List<Cell> around(LocalPlayer player, Layer layer) {
		Map<Item, Boolean> gets = new HashMap<>();
		List<Cell> open = open(layer).stream().filter(cell -> cell.status == Status.CLICK || gets.computeIfAbsent(cell.item, item ->
			stock.has(player, item) || config.supplies.get() != Supplies.OFF && supplier.mayAsk(item))).toList();
		double nearest = Math.sqrt(open.stream().mapToDouble(cell -> cell.pos.distToCenterSqr(player.position())).min().orElse(0));
		return open.stream().filter(cell -> cell.pos.closerToCenterThan(player.position(), nearest + AROUND)).sorted(nearest(player)).toList();
	}

	/** In Auto mode the lower layer comes first. */
	private Comparator<Cell> nearest(LocalPlayer player) {
		Comparator<Cell> nearest = Comparator.comparingDouble(cell -> cell.pos.distToCenterSqr(player.position()));
		return walks(player) ? Comparator.comparingInt((Cell cell) -> cell.layer().y).thenComparing(nearest) : nearest;
	}

	/** What these blocks need and the inventory does not have, in their order. */
	private static Map<Item, Integer> lack(LocalPlayer player, List<Cell> cells) {
		Map<Item, Integer> lack = new LinkedHashMap<>();
		cells.forEach(cell -> lack.merge(cell.item, cell.need(), Integer::sum));
		lack.replaceAll((item, need) -> need - Stock.count(player, item));
		lack.values().removeIf(need -> need <= 0);
		return lack;
	}

	/** Goes to get what the first of these blocks lack. False when they lack nothing, or there is nowhere to get it. */
	private boolean buy(LocalPlayer player, List<Cell> cells) {
		if (config.supplies.get() == Supplies.OFF) {
			return false;
		}
		Map<Item, Integer> lack = lack(player, cells);
		int slots = lack.entrySet().stream().mapToInt(entry -> Math.ceilDiv(entry.getValue(), entry.getKey().getDefaultMaxStackSize())).sum();
		return lack.keySet().stream().filter(supplier::mayAsk).findFirst()
			.map(item -> supplier.start(player, item, lack.get(item), slots, plan, false)).orElse(false);
	}

	private boolean addSupports() {
		return config.support.get() != Blocks.AIR && plan.addSupports(config.support.get().defaultBlockState());
	}

	private void finishOrRetry(LocalPlayer player, long deadline) {
		if (!placed.isEmpty()) {
			return;
		}
		if (plan.left() > 0 && blocks > blocksAtRetry) {
			// Blocks placed since the last try may support what was not possible before.
			blocksAtRetry = blocks;
			plan.unblockAll();
			targets.reset();
			return;
		}
		if (plan.left() > 0 && config.support.get() != Blocks.AIR && walks(player) && plan.areSupportsDone() && !targets.isScaffoldDone()) {
			say("Looking for a way to the blocks that are left", false);
			List<BlockPos> way = targets.scaffold(player, deadline);
			if (way != null) {
				plan.addSupports(way, config.support.get().defaultBlockState());
			}
			return;
		}
		if (plan.left() > 0 && addSupports()) {
			plan.unblockAll();
			targets.reset();
			return;
		}
		String rest = rest();
		if (plan.left() > 0) {
			pause(rest, true);
		} else {
			String message = "Done. Blocks placed: " + blocks + (rest.isEmpty() ? "" : ". " + rest);
			post(message);
			end(message, false);
		}
	}

	/** What is not built and why. */
	private String rest() {
		List<String> parts = new ArrayList<>();
		long far = plan.cells.stream().filter(cell -> cell.status == null).count();
		if (far > 0) {
			parts.add("In chunks that are not loaded: " + far + ". Go closer");
		}
		Map<String, Cell> reasons = new LinkedHashMap<>();
		plan.cells.stream().filter(cell -> cell.blocked != null).forEach(cell -> reasons.putIfAbsent(cell.blocked, cell));
		if (!reasons.isEmpty()) {
			parts.add("Blocks left: " + (plan.left() - far));
			reasons.values().stream().limit(2).forEach(cell -> parts.add(name(cell) + " " + cell.blocked));
		}
		if (plan.wrong() > 0) {
			Cell cell = plan.cells.stream().filter(c -> c.status == Status.WRONG).findFirst().orElseThrow();
			parts.add("Different in the world: " + plan.wrong() + ", first: " + name(cell) + ". Break them yourself");
		}
		if (!plan.byHand.isEmpty()) {
			parts.add("Place by hand: " + plan.byHand.reference2IntEntrySet().stream().limit(3)
				.map(entry -> entry.getIntValue() + " " + entry.getKey().getName().getString()).collect(Collectors.joining(", ")));
		}
		if (plan.supports() > 0) {
			parts.add("Supports to remove: " + plan.supports());
		}
		if (plan.outside() > 0) {
			parts.add("Outside the world limits: " + plan.outside());
		}
		return String.join(". ", parts);
	}

	private static String name(Cell cell) {
		return cell.wanted.getBlock().getName().getString() + " at " + cell.pos.toShortString();
	}

	// ---- one block ----

	/** Still means that the player stood and crouched the same way in the last two ticks. */
	private void work(LocalPlayer player, boolean still) {
		Cell cell = job.cell();
		Click click = job.click();
		plan.refresh(cell);
		if (!cell.isOpen() || tick > jobEnds || job == turned) {
			miss();
			return;
		}
		if (cell.status != Status.CLICK && !stock.hold(player, cell.item)) {
			if (!stock.has(player, cell.item)) {
				drop(0);
			}
			return;
		}
		boolean facing = isFacing(cell);
		boolean exact = facing && !click.turned();
		if (!exact && tick < viewUntil) {
			return;
		}
		boolean other = click.turned() && !config.easyPlace.get();
		// The camera has to rest for another mod, or its last bit of turning would tell the server a new view.
		int holdTicks = exact ? FACING_TICKS : other ? 1 : 0;
		boolean steady = still || !facing || !config.stability.get() || !walks(player);
		if (click.jump() != null) {
			jump(player, cell, click, facing, holdTicks, steady);
			return;
		}
		if (walks(player)) {
			keys.walk(false, false, click.sneak());
		} else {
			keys.sneak(click.sneak());
		}
		if (click.look(player).length() > player.blockInteractionRange()) {
			drop(0);
			return;
		}
		if (aim.at(player, click, facing && config.flick.get(), holdTicks) && steady && tick >= clickAt) {
			if (click.turned() && !other) {
				BlockState before = level.getBlockState(cell.pos);
				turned = job;
				easyPlace.place(player, cell, click, () -> clicked(player, cell, before, false));
			} else {
				click(player, cell, click);
			}
		}
	}

	static boolean isFacing(Cell cell) {
		return cell.status != Status.CLICK && (Fit.hasDirection(cell.wanted) || cell.wanted.getBlock() instanceof BaseRailBlock);
	}

	/** Builds below the player's own feet, to get higher together with the wall. */
	private void jump(LocalPlayer player, Cell cell, Click click, boolean facing, int holdTicks, boolean steady) {
		aim.look(player, Clicks.yaw(click.jump()), Clicks.pitch(click.jump()), facing && config.flick.get());
		boolean ready = aim.left(player) < 1 && aim.held() >= holdTicks && tick >= clickAt && player.getLastSentInput().shift() == click.sneak();
		keys.walk(false, ready && steady && player.onGround(), click.sneak());
		if (ready && player.getY() >= cell.pos.getY() + 1) {
			click(player, cell, click);
		}
	}

	private boolean walks(LocalPlayer player) {
		return config.mode.get() == Mode.AUTO && !player.getAbilities().flying;
	}

	private void miss() {
		Cell cell = job.cell();
		drop(10);
		if (cell.isOpen() && ++cell.tries > MISSES_PER_BLOCK) {
			plan.block(cell, "could not be clicked, something may be in the way");
		}
	}

	private void drop(int skipTicks) {
		job.cell().skipUntil = tick + skipTicks;
		job = null;
		targets.reset();
	}

	private void click(LocalPlayer player, Cell cell, Click click) {
		BlockState before = level.getBlockState(cell.pos);
		if (!Clicks.click(player, cell, click.sneak(), click.turned())) {
			// At a flat angle the last degrees count, so only a finished turn is a miss. Plans this block again.
			if (aim.left(player) < 1) {
				miss();
			}
			return;
		}
		clicked(player, cell, before, isFacing(cell));
	}

	/** The click is on its way. With facing, the camera turned the block. */
	private void clicked(LocalPlayer player, Cell cell, BlockState before, boolean facing) {
		PlayerInfo info = player.connection.getPlayerInfo(player.getUUID());
		int due = tick + (isFacing(cell) ? ticks(config.confirmTime.lo()) : SETTLE_TICKS) + Math.min(40, info == null ? 0 : ticks(info.getLatency()));
		placed.add(new Placed(cell, before, due, isFacing(cell)));
		boolean turns = isFacing(cell) && (Fit.turnsWithView(cell.wanted) || cell.wanted.getBlock() instanceof BaseRailBlock);
		clickAt = tick + (int) Math.round((turns && config.directionalDelay.get() ? config.directionalTicks : config.placeDelay).sample(random));
		if (config.holdAim.get() && facing) {
			viewUntil = tick + ticks(config.holdAimTime.lo());
		}
		drop(due - tick + 1);
	}

	/** The game shows a block before the server has answered the click. The editor of a placed sign has to be closed first, which isWaiting does. */
	private boolean stands(Placed last) {
		return mc.screen == null && level.getBlockState(last.cell.pos) != last.before && answered >= level.getBlockStatePredictionHandler().currentSequence();
	}

	/** After the server had time to answer, checks what is really there. A directional block holds up the build, so that one is done as soon as it stands. */
	private void confirm() {
		for (Placed last : List.copyOf(placed)) {
			if (last.due > tick && !(last.facing && stands(last))) {
				continue;
			}
			placed.remove(last);
			Cell cell = last.cell;
			int tries = cell.tries;
			plan.refresh(cell);
			if (level.getBlockState(cell.pos) != last.before) {
				blocks++;
				undone = 0;
				recent.addLast(activeTicks);
				if (config.breaks.get() && server() != null && blocks >= nextBreak) {
					nextBreak = blocks + config.blockCount.asInt();
					breakUntil = tick + config.breakMinutes.asInt() * 1200;
				}
				continue;
			}
			undone++;
			cell.tries = tries + 1;
			if (cell.tries >= REFUSALS_PER_BLOCK) {
				plan.block(cell, "was refused by the server");
			}
			if (config.ghostStop.get() && undone >= config.ghostCount.asInt()) {
				pause("The server undid the last " + undone + " blocks. You may not be allowed to build here", true);
				return;
			}
		}
	}
}
