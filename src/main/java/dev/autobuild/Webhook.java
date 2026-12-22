package dev.autobuild;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import net.minecraft.ChatFormatting;

/** Sends the mod's own chat messages to the player's Discord webhook. */
final class Webhook {
	private static final Duration TIMEOUT = Duration.ofSeconds(10);
	private static HttpClient client;

	private Webhook() {
	}

	/** The body without coordinates, because a channel can have more readers than the player. */
	static String body(String message) {
		JsonObject mentions = new JsonObject();
		mentions.add("parse", new JsonArray());
		JsonObject body = new JsonObject();
		body.addProperty("content", "[AutoBuild] " + ChatFormatting.stripFormatting(message).replaceAll("( at)? -?\\d+, -?\\d+, -?\\d+", ""));
		body.add("allowed_mentions", mentions);
		return body.toString();
	}

	static void send(String address, String message) {
		if (address.isEmpty()) {
			return;
		}
		if (client == null) {
			client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
		}
		HttpRequest request = HttpRequest.newBuilder(URI.create(address)).timeout(TIMEOUT).header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body(message))).build();
		client.sendAsync(request, HttpResponse.BodyHandlers.discarding()).whenComplete((response, error) -> {
			// The address is a secret, so it stays out of the log. Error texts can contain it.
			if (error != null || response.statusCode() >= 300) {
				AutoBuild.LOG.warn("The webhook did not take a message: {}", error != null ? "no connection" : "HTTP " + response.statusCode());
			}
		});
	}
}
