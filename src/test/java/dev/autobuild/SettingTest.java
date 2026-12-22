package dev.autobuild;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettingTest {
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
		Files.writeString(file, "{\"placeDelayTicks\": \"fast\", \"holdAimMs\": 0, \"aimSpeed\": [500, -3], \"takeBreaks\": [], \"planTimeMs\": 20}");
		Config config = new Config(file);
		config.load();
		assertEquals("4 - 8", config.placeDelay.text());
		assertEquals(100, config.holdAim.asInt());
		assertEquals("2 - 90", config.aimSpeed.text());
		assertTrue(config.breaks.get());
		assertEquals(20, config.planTime.asInt());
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
				double step = Aim.step(left, 170, before, 12, 24, 15, vary, 1);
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
				counts[Targets.slice(x, z, 3)]++;
			}
		}
		for (int count : counts) {
			assertEquals(41 * 41 / 3.0, count, 40);
		}
	}
}
