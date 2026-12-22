package dev.autobuild;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;

/** One option. Values from the config file or the keyboard are checked and kept inside their limits. */
public abstract sealed class Setting {
	public final String key;
	public final String label;
	public final String help;

	private Setting(String key, String label, String help) {
		this.key = key;
		this.label = label;
		this.help = help;
	}

	public abstract void reset();

	public abstract String text();

	abstract JsonElement save();

	/** Throws a RuntimeException when the value has the wrong type. */
	abstract void load(JsonElement json);

	public static final class Bool extends Setting {
		private final boolean initial;
		private boolean value;

		Bool(String key, String label, boolean initial, String help) {
			super(key, label, help);
			this.initial = initial;
			reset();
		}

		public boolean get() {
			return value;
		}

		public void set(boolean value) {
			this.value = value;
		}

		@Override
		public void reset() {
			value = initial;
		}

		@Override
		public String text() {
			return value ? "On" : "Off";
		}

		@Override
		JsonElement save() {
			return new JsonPrimitive(value);
		}

		@Override
		void load(JsonElement json) {
			value = json.getAsBoolean();
		}
	}

	public static final class Choice<E extends Enum<E>> extends Setting {
		private final E initial;
		private E value;

		Choice(String key, String label, E initial, String help) {
			super(key, label, help);
			this.initial = initial;
			reset();
		}

		public E get() {
			return value;
		}

		public void set(E value) {
			this.value = value;
		}

		public void cycle(int step) {
			E[] all = initial.getDeclaringClass().getEnumConstants();
			value = all[Math.floorMod(value.ordinal() + step, all.length)];
		}

		@Override
		public void reset() {
			value = initial;
		}

		@Override
		public String text() {
			return value.toString();
		}

		@Override
		JsonElement save() {
			return new JsonPrimitive(value.name());
		}

		@Override
		void load(JsonElement json) {
			value = Enum.valueOf(initial.getDeclaringClass(), json.getAsString());
		}
	}

	/** A number, or a minimum and a maximum from which a fresh value is drawn each time. */
	public static final class Num extends Setting {
		public final double min;
		public final double max;
		public final double step;
		public final boolean range;
		private final double[] initial;
		private double lo;
		private double hi;

		private Num(String key, String label, double lo, double hi, boolean range, double min, double max, double step, String help) {
			super(key, label, help);
			this.min = min;
			this.max = max;
			this.step = step;
			this.range = range;
			initial = new double[] {lo, hi};
			reset();
		}

		static Num one(String key, String label, double value, double min, double max, double step, String help) {
			return new Num(key, label, value, value, false, min, max, step, help);
		}

		static Num range(String key, String label, double lo, double hi, double min, double max, double step, String help) {
			return new Num(key, label, lo, hi, true, min, max, step, help);
		}

		public double lo() {
			return lo;
		}

		public double hi() {
			return hi;
		}

		public int asInt() {
			return (int) Math.round(lo);
		}

		public double sample(Random random) {
			return lo + random.nextDouble() * (hi - lo);
		}

		/** Rounds, clamps to the limits and puts the two ends in order. */
		public void set(double a, double b) {
			a = tidy(a);
			b = range ? tidy(b) : a;
			lo = Math.min(a, b);
			hi = Math.max(a, b);
		}

		private double tidy(double value) {
			if (Double.isNaN(value)) {
				throw new IllegalArgumentException("Not a number");
			}
			// Finer than the slider, so a typed value stays as it is.
			double parts = step < 1 ? 100 : 1;
			return Math.round(Math.clamp(value, min, max) * parts) / parts;
		}

		/** Takes typed text for the low or the high end, which moves the other end when needed. Returns false and changes nothing for anything but a number inside the limits. */
		public boolean type(String text, boolean low) {
			if (!text.strip().matches("-?\\d+(\\.\\d*)?")) {
				return false;
			}
			double value = Double.parseDouble(text.strip());
			if (value < min || value > max) {
				return false;
			}
			set(low ? value : Math.min(value, lo), low ? Math.max(value, hi) : value);
			return true;
		}

		@Override
		public void reset() {
			set(initial[0], initial[1]);
		}

		@Override
		public String text() {
			return range ? show(lo) + " - " + show(hi) : show(lo);
		}

		public static String show(double value) {
			return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
		}

		@Override
		JsonElement save() {
			if (!range) {
				return new JsonPrimitive(lo);
			}
			JsonArray both = new JsonArray();
			both.add(lo);
			both.add(hi);
			return both;
		}

		@Override
		void load(JsonElement json) {
			if (range) {
				set(json.getAsJsonArray().get(0).getAsDouble(), json.getAsJsonArray().get(1).getAsDouble());
			} else {
				set(json.getAsDouble(), json.getAsDouble());
			}
		}
	}

	/** An https address, or nothing. It can hold a password, so text() never shows it. */
	public static final class Address extends Setting {
		private String value = "";

		Address(String key, String label, String help) {
			super(key, label, help);
		}

		public String get() {
			return value;
		}

		public static boolean isValid(String text) {
			try {
				URI uri = new URI(text);
				return text.isEmpty() || "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
			} catch (URISyntaxException e) {
				return false;
			}
		}

		public void set(String text) {
			if (!isValid(text)) {
				throw new IllegalArgumentException("Not an https address");
			}
			value = text;
		}

		@Override
		public void reset() {
			value = "";
		}

		@Override
		public String text() {
			return value.isEmpty() ? "Click to edit" : "Set. Click to edit";
		}

		@Override
		JsonElement save() {
			return new JsonPrimitive(value);
		}

		@Override
		void load(JsonElement json) {
			set(json.getAsString());
		}
	}

	/** A full, plain block, or none. */
	public static final class Material extends Setting {
		private Block value = Blocks.AIR;

		Material(String key, String label, String help) {
			super(key, label, help);
		}

		/** Air means none. */
		public Block get() {
			return value;
		}

		public static boolean isValid(Block block) {
			return block == Blocks.AIR || block.asItem() != Items.AIR && !(block instanceof FallingBlock) && !(block instanceof EntityBlock)
				&& block.defaultBlockState().isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		}

		public void set(Block block) {
			if (!isValid(block)) {
				throw new IllegalArgumentException("Not a full block");
			}
			value = block;
		}

		@Override
		public void reset() {
			value = Blocks.AIR;
		}

		@Override
		public String text() {
			return value == Blocks.AIR ? "None" : value.getName().getString();
		}

		@Override
		JsonElement save() {
			return new JsonPrimitive(BuiltInRegistries.BLOCK.getKey(value).toString());
		}

		@Override
		void load(JsonElement json) {
			set(BuiltInRegistries.BLOCK.getOptional(Identifier.parse(json.getAsString())).orElseThrow());
		}
	}
}
