package com.cnamfoc.whitelistapi;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

public final class FloodgateXuidResolver {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    private FloodgateXuidResolver() {
    }

    public static UUID resolve(String gamertag, Config config) {
        String base = config.bedrockXuidApi.trim().replaceAll("/+$", "");
        String encoded = URLEncoder.encode(gamertag, StandardCharsets.UTF_8).replace("+", "%20");

        final URI uri;
        final HttpRequest request;
        try {
            uri = URI.create(base + "/v2/xbox/xuid/" + encoded);
            request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMillis(config.bedrockLookupTimeoutMs))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
        } catch (IllegalArgumentException e) {
            throw new ApiException(502, "xuid_lookup_failed", "Invalid bedrockXuidApi/URL: " + base);
        }

        final HttpResponse<String> response;
        try {
            response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "xuid_lookup_interrupted", "Interrupted while resolving XUID");
        } catch (Exception e) {
            throw new ApiException(502, "xuid_lookup_failed", "Could not reach XUID API " + uri + ": " + e);
        }

        JsonObject json = null;
        try {
            json = JsonParser.parseString(response.body()).getAsJsonObject();
        } catch (Exception ignored) {
        }

        if (json != null) {
            JsonElement xuid = json.get("xuid");
            if (xuid != null && !xuid.isJsonNull()) {
                try {
                    return new UUID(0L, Long.parseLong(xuid.getAsString()));
                } catch (NumberFormatException e) {
                    throw new ApiException(502, "xuid_lookup_failed", "XUID API returned an invalid xuid");
                }
            }
        }

        String detail = null;
        if (json != null && json.has("message")) {
            detail = json.get("message").getAsString();
        }
        if (response.statusCode() == 400 || response.statusCode() == 404 || response.statusCode() == 503) {
            throw new ApiException(422, "bedrock_player_unknown",
                    "Could not resolve Bedrock gamertag '" + gamertag + "'"
                            + (detail != null ? ": " + detail : "")
                            + " (pass uuid explicitly or let the player join once)");
        }
        throw new ApiException(502, "xuid_lookup_failed",
                "XUID API returned HTTP " + response.statusCode() + (detail != null ? ": " + detail : ""));
    }
}
