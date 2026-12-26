package dev.autobuild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettingTest {
	@BeforeAll
	static void start() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@TempDir
	Path dir;

	@Test
	void savesAndLoads() {
		Config config = new Config(dir.resolve("autobuild.json"));
		config.placeDelay.set(12, 7);
		config.mode.set(Config.Mode.PRINTER);
		config.teamwork.set(true);
		config.allowedServers.add("example.org");
		config.save();

		Config again = new Config(dir.resolve("autobuild.json"));
		again.load();
		assertEquals("7 - 12", again.placeDelay.text());
		assertEquals(Config.Mode.PRINTER, again.mode.get());
		assertTrue(again.teamwork.get());
		assertEquals(config.allowedServers, again.allowedServers);
	}

	@Test
	void badValuesKeepTheDefaultAndGoodOnesAreKeptInsideTheLimits() throws Exception {
		Path file = dir.resolve("autobuild.json");
		Files.writeString(file, "{\"placeDelayTicks\": \"fast\", \"holdAimMs\": 150, \"holdAimAfterMs\": -5, \"aimSpeed\": [500, -3], \"takeBreaks\": [], \"planTimeMs\": 20}");
		Config config = new Config(file);
		config.load();
		assertEquals("4 - 8", config.placeDelay.text());
		assertEquals(0, config.holdAimTime.asInt());
		assertEquals("2 - 90", config.aimSpeed.text());
		assertTrue(config.breaks.get());
		assertEquals(20, config.planTime.asInt());
	}

	@Test
	void anOldHoldAimValueDoesNotReplaceTheNewDefault() throws Exception {
		Path file = dir.resolve("autobuild.json");
		Files.writeString(file, "{\"holdAimMs\": 150}");
		Config config = new Config(file);
		config.load();
		assertFalse(config.holdAim.get());
		assertEquals(200, config.holdAimTime.asInt());
	}

	@Test
	void typedValuesAreExactAndSurviveSaving() {
		Config config = new Config(dir.resolve("autobuild.json"));
		assertTrue(config.buyLimit.type("1234567", true));
		assertTrue(config.holdAimTime.type(" 135 ", true));
		assertTrue(config.priceLimit.type("1.25", true));
		assertTrue(config.layerFall.type("-7", true));
		config.save();
		Config again = new Config(dir.resolve("autobuild.json"));
		again.load();
		assertEquals("1234567", again.buyLimit.text());
		assertEquals("135", again.holdAimTime.text());
		assertEquals("1.25", again.priceLimit.text());
		assertEquals("-7", again.layerFall.text());
		for (String bad : new String[] {"", "-", "abc", "1e3", "NaN", "0x10", "5f", "1001", "-1", "99999999999999999999"}) {
			assertFalse(config.holdAimTime.type(bad, true), bad);
			assertEquals("135", config.holdAimTime.text());
		}
	}

	@Test
	void typedRangesStayInOrder() {
		Setting.Num delay = new Config(dir).placeDelay;
		assertTrue(delay.type("6", true));
		assertEquals("6 - 8", delay.text());
		assertTrue(delay.type("20", false));
		assertEquals("6 - 20", delay.text());
		assertTrue(delay.type("30", true));
		assertEquals("30 - 30", delay.text());
		assertTrue(delay.type("10", false));
		assertEquals("10 - 10", delay.text());
		assertFalse(delay.type("41", false));
		assertEquals("10 - 10", delay.text());
	}

	@Test
	void optionsShowOnlyWhileTheyDoSomething() {
		Config config = new Config(dir);
		List<Setting> hidden = List.of(config.holdAimTime, config.directionalTicks, config.smartInventory, config.sell, config.useOrders, config.orderWait, config.orderDelay, config.orderDelayTime,
			config.nextPage, config.priceLimit, config.buyLimit, config.blockFamily, config.useHome,
			config.homeSlot, config.useBackup, config.backupSlot, config.layerFailsafe, config.layerFall, config.commandDelay);
		assertEquals(hidden, config.all.stream().filter(setting -> !config.isShown(setting)).toList());
		config.easyPlace.set(true);
		assertFalse(config.isShown(config.withoutEasyPlace));
		config.breaks.set(false);
		config.ghostStop.set(false);
		assertFalse(config.isShown(config.blockCount) || config.isShown(config.breakMinutes) || config.isShown(config.ghostCount));
		config.holdAim.set(true);
		config.directionalDelay.set(true);
		assertTrue(config.isShown(config.holdAimTime));
		assertTrue(config.isShown(config.afkFps));
		config.afk.set(false);
		assertFalse(config.isShown(config.afkFps));

		config.autoEat.set(Config.Food.STEAK);
		assertTrue(config.isShown(config.buyLimit) && config.isShown(config.priceLimit) && config.isShown(config.nextPage) && config.isShown(config.commandDelay));
		assertTrue(config.isShown(config.sell));
		assertFalse(config.isShown(config.useOrders) || config.isShown(config.useHome) || config.isShown(config.smartInventory));
		config.autoEat.set(Config.Food.OFF);
		config.useHome.set(true);
		config.useBackup.set(true);
		assertFalse(config.isShown(config.homeSlot), "no homes without supplies");
		config.supplies.set(Config.Supplies.GIVE);
		assertTrue(config.isShown(config.useBackup) && config.isShown(config.layerFall));
		assertFalse(config.isShown(config.homeSlot) || config.isShown(config.backupSlot) || config.isShown(config.buyLimit));
		for (Config.Supplies server : List.of(Config.Supplies.DONUT, Config.Supplies.HUGO)) {
			config.supplies.set(server);
			hidden.stream().forEach(setting -> assertTrue(config.isShown(setting), setting.label));
		}
		config.orderDelay.set(false);
		assertFalse(config.isShown(config.orderDelayTime));
		config.orderDelay.set(true);
		config.useOrders.set(false);
		config.useBackup.set(false);
		config.layerFailsafe.set(false);
		assertFalse(config.isShown(config.orderWait) || config.isShown(config.orderDelay) || config.isShown(config.orderDelayTime) || config.isShown(config.backupSlot) || config.isShown(config.layerFall));
	}

	@Test
	void commandsNeverHoldCharactersThatAServerDisconnectsFor() {
		assertEquals("ah golden carrot stack", Typing.clean("ah \u00a76\u00a7lgolden \u00a7rcarrot\u007f stack\n\u0001\u00a7"));
		assertEquals("give @s minecraft:stone 64", Typing.clean("give @s minecraft:stone 64"));
	}

	@Test
	void brokenFileIsSetAside() throws Exception {
		Path file = dir.resolve("autobuild.json");
		Files.writeString(file, "not json {");
		Config config = new Config(file);
		config.load();
		assertFalse(Files.exists(file));
		assertEquals("not json {", Files.readString(dir.resolve("autobuild.json.broken")));
	}

	@Test
	void samplesStayInRangeAndRepeatWithTheSameSeed() {
		Setting.Num range = new Config(dir).placeDelay;
		Random random = new Random(7);
		Random same = new Random(7);
		for (int i = 0; i < 1000; i++) {
			double value = range.sample(random);
			assertTrue(value >= range.lo() && value <= range.hi());
			assertEquals(value, range.sample(same));
		}
	}

	@Test
	void turnsStartAndStopSmoothlyAndAlwaysEnd() {
		for (boolean vary : new boolean[] {true, false}) {
			double left = 170;
			double before = 0;
			int ticks = 0;
			while (left > 0) {
				double step = Aim.step(left, 170, before, 12, 24, 15, vary);
				assertTrue(step > 0 && step <= Math.min(24, left));
				assertTrue(step <= before + 12, "jump from " + before + " to " + step);
				assertTrue(left <= 1.5 || step <= left * 0.7 + 1e-9, "sudden stop");
				left -= step;
				before = step;
				assertTrue(++ticks < 30);
			}
			assertEquals(0, left);
		}
	}

	@Test
	void cameraNeverLooksExactlyAlongAnAxis() {
		for (float yaw : new float[] {-270, -180, -90, 0, 90, 180, 270, 360, 450, 89.99F, 90.01F, -90.2F}) {
			float axis = Math.round(yaw / 90) * 90F;
			float moved = Aim.offAxis(yaw);
			assertTrue(Math.abs(moved - axis) > 0.29, yaw + " became " + moved);
			assertTrue(Math.abs(moved - yaw) < 0.31, yaw + " became " + moved);
			assertEquals(moved, Aim.offAxis(moved), 0.001);
		}
		assertEquals(45, Aim.offAxis(45));
	}

	@Test
	void webhookOnlyTakesHttps() {
		Setting.Address webhook = new Config(dir).webhook;
		webhook.set("https://discord.com/api/webhooks/1/secret");
		assertFalse(webhook.text().contains("secret"));
		for (String bad : new String[] {"http://discord.com/x", "discord.com", "https://", "https://user:pass@discord.com/x", "https://a b", "file:///etc/passwd"}) {
			assertThrows(IllegalArgumentException.class, () -> webhook.set(bad), bad);
		}
		webhook.set("");
		assertEquals("", webhook.get());
	}

	@Test
	void slicesShareTheCircle() {
		int[] counts = new int[3];
		for (int x = -20; x <= 20; x++) {
			for (int z = -20; z <= 20; z++) {
				counts[Team.slice(x, z, 3)]++;
			}
		}
		for (int count : counts) {
			assertEquals(41 * 41 / 3.0, count, 40);
		}
	}
}
