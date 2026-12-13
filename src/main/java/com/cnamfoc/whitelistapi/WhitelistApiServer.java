package com.cnamfoc.whitelistapi;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteList;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.util.StringUtil;

public final class WhitelistApiServer {
    private static final WhitelistApiServer INSTANCE = new WhitelistApiServer();
    private static final Gson GSON = new GsonBuilder().create();
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private static final int SERVER_TASK_TIMEOUT_SECONDS = 10;

    private volatile HttpServer httpServer;
    private volatile MinecraftServer server;
    private ExecutorService executor;

    private WhitelistApiServer() {
    }

    public static WhitelistApiServer instance() {
        return INSTANCE;
    }

    public synchronized void start(MinecraftServer minecraftServer) {
        if (this.httpServer != null) {
            return;
        }

        this.server = minecraftServer;
        Config config = WhitelistApiMod.config();

        try {
            HttpServer http = HttpServer.create(new InetSocketAddress(config.bindAddress, config.port), 0);
            http.createContext("/whitelist/add", exchange -> handle(exchange, true));
            http.createContext("/whitelist/remove", exchange -> handle(exchange, false));

            this.executor = Executors.newFixedThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "WhitelistAPI-HTTP");
                thread.setDaemon(true);
                return thread;
            });
            http.setExecutor(this.executor);
            http.start();

            this.httpServer = http;
            Runtime.getRuntime().addShutdownHook(new Thread(this::stop, "WhitelistAPI-shutdown"));
            WhitelistApiMod.LOGGER.info(
                    "Whitelist API listening on http://{}:{}/whitelist/{add,remove}",
                    config.bindAddress, config.port);
        } catch (IOException e) {
            WhitelistApiMod.LOGGER.error(
                    "Failed to start Whitelist API HTTP server on {}:{}", config.bindAddress, config.port, e);
        }
    }

    public synchronized void stop() {
        HttpServer http = this.httpServer;
        this.httpServer = null;
        if (http != null) {
            http.stop(0);
        }

        ExecutorService pool = this.executor;
        this.executor = null;
        if (pool != null) {
            pool.shutdown();
        }

        this.server = null;
    }

    private void handle(HttpExchange exchange, boolean add) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            if (!"GET".equalsIgnoreCase(method) && !"POST".equalsIgnoreCase(method)) {
                respond(exchange, 405, error("method_not_allowed", "Use GET or POST"));
                return;
            }

            Map<String, String> params = parseParams(exchange);
            String key = params.get("key");
            if (key == null || key.isEmpty()) {
                key = exchange.getRequestHeaders().getFirst("X-Api-Key");
            }
            if (!keyMatches(key)) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "X-Api-Key");
                respond(exchange, 401, error("unauthorized", "Missing or invalid API key"));
                return;
            }

            String name = params.get("name");
            if (name == null) {
                name = params.get("player");
            }
            validateName(name);

            UUID uuid = null;
            String uuidParam = params.get("uuid");
            if (uuidParam != null && !uuidParam.isBlank()) {
                uuid = parseUuid(uuidParam);
                if (uuid == null) {
                    respond(exchange, 400, error("invalid_uuid", "uuid must contain 32 or 36 hex characters"));
                    return;
                }
            }

            Config config = WhitelistApiMod.config();
            String bedrockParam = params.get("bedrock");
            final boolean bedrock;
            if (bedrockParam == null) {
                bedrock = name.startsWith(config.prefix());
            } else if ("true".equalsIgnoreCase(bedrockParam) || "1".equals(bedrockParam)) {
                bedrock = true;
            } else if ("false".equalsIgnoreCase(bedrockParam) || "0".equals(bedrockParam)) {
                bedrock = false;
            } else {
                respond(exchange, 400, error("invalid_bedrock", "bedrock must be true or false"));
                return;
            }

            Request request = buildRequest(name, bedrock, uuid, config);
            ApiResponse result = add ? addPlayer(request) : removePlayer(request);
            respond(exchange, result.status, result.body);
        } catch (ApiException e) {
            respond(exchange, e.status, error(e.code, e.getMessage()));
        } catch (Exception e) {
            WhitelistApiMod.LOGGER.error("Whitelist API request failed", e);
            try {
                respond(exchange, 500, error("internal_error", e.getClass().getSimpleName() + ": " + e.getMessage()));
            } catch (IOException ignored) {
            }
        }
    }

    private ApiResponse addPlayer(Request request) throws Exception {
        NameAndId existing = callOnServer(() -> findExisting(request, whitelist()), "add");
        if (existing != null) {
            return new ApiResponse(200, addBody(request, existing, true, whitelistEnabled()));
        }

        NameAndId profile = resolveProfile(request);

        ApiResponse response = callOnServer(() -> {
            UserWhiteList whitelist = whitelist();
            NameAndId duplicate = findExisting(request, whitelist);
            if (duplicate == null) {
                duplicate = whitelist.getEntries().stream()
                        .map(UserWhiteListEntry::getUser)
                        .filter(user -> user != null && user.id().equals(profile.id()))
                        .findFirst()
                        .orElse(null);
            }
            if (duplicate != null) {
                return new ApiResponse(200, addBody(request, duplicate, true, server.isUsingWhitelist()));
            }

            whitelist.add(new UserWhiteListEntry(profile));
            WhitelistApiMod.LOGGER.info("Whitelist API added {} ({})", profile.name(), profile.id());
            return new ApiResponse(200, addBody(request, profile, false, server.isUsingWhitelist()));
        }, "add");

        return response;
    }

    private ApiResponse removePlayer(Request request) throws Exception {
        return callOnServer(() -> {
            UserWhiteList whitelist = whitelist();
            Set<String> names = matchNames(request, true);

            List<NameAndId> removed = new ArrayList<>();
            for (UserWhiteListEntry entry : whitelist.getEntries()) {
                NameAndId user = entry.getUser();
                if (user == null) {
                    continue;
                }

                boolean matches = names.contains(user.name().toLowerCase(Locale.ROOT))
                        || (request.uuid() != null && user.id().equals(request.uuid()));
                if (matches) {
                    removed.add(user);
                }
            }

            if (removed.isEmpty()) {
                JsonObject body = baseBody("remove", request);
                body.addProperty("success", false);
                body.addProperty("error", "not_whitelisted");
                body.addProperty("message", "Player is not on the whitelist");
                body.addProperty("removed", 0);
                body.addProperty("whitelistEnabled", server.isUsingWhitelist());
                return new ApiResponse(404, body);
            }

            for (NameAndId user : removed) {
                whitelist.remove(user);
            }
            server.kickUnlistedPlayers();

            JsonObject body = baseBody("remove", request);
            body.addProperty("success", true);
            body.addProperty("removed", removed.size());
            JsonArray entries = new JsonArray();
            for (NameAndId user : removed) {
                JsonObject entry = new JsonObject();
                entry.addProperty("name", user.name());
                entry.addProperty("uuid", user.id().toString());
                entries.add(entry);
                WhitelistApiMod.LOGGER.info("Whitelist API removed {} ({})", user.name(), user.id());
            }
            body.add("removedEntries", entries);
            body.addProperty("whitelistEnabled", server.isUsingWhitelist());
            return new ApiResponse(200, body);
        }, "remove");
    }

    private NameAndId resolveProfile(Request request) {
        if (request.uuid() != null) {
            return new NameAndId(request.uuid(), request.name());
        }

        if (request.bedrock()) {
            UUID uuid = FloodgateXuidResolver.resolve(request.gamertag(), WhitelistApiMod.config());
            return new NameAndId(uuid, request.name());
        }

        MinecraftServer current = this.server;
        if (current == null) {
            throw new ApiException(503, "server_unavailable", "Minecraft server is not running");
        }

        if (!current.usesAuthentication()) {
            return NameAndId.createOffline(request.name());
        }

        Optional<NameAndId> resolved = current.services().nameToIdCache().get(request.name());
        if (resolved.isEmpty()) {
            throw new ApiException(422, "unknown_player",
                    "Could not resolve Java player '" + request.name() + "', pass uuid explicitly");
        }
        return resolved.get();
    }

    private NameAndId findExisting(Request request, UserWhiteList whitelist) {
        Set<String> names = matchNames(request, false);
        for (UserWhiteListEntry entry : whitelist.getEntries()) {
            NameAndId user = entry.getUser();
            if (user != null && names.contains(user.name().toLowerCase(Locale.ROOT))) {
                return user;
            }
        }
        return null;
    }

    private static Set<String> matchNames(Request request, boolean includeBedrockVariant) {
        Set<String> names = new LinkedHashSet<>();
        names.add(request.name().toLowerCase(Locale.ROOT));
        names.add(request.rawName().toLowerCase(Locale.ROOT));

        if (request.bedrock()) {
            names.add(request.gamertag().toLowerCase(Locale.ROOT));
        } else if (includeBedrockVariant) {
            Config config = WhitelistApiMod.config();
            String prefix = config.prefix();
            String gamertag = request.rawName();
            if (gamertag.startsWith(prefix)) {
                gamertag = gamertag.substring(prefix.length());
            }
            String prefixed = prefix + (config.bedrockReplaceSpaces ? gamertag.replace(' ', '_') : gamertag);
            names.add(prefixed.toLowerCase(Locale.ROOT));
        }

        return names;
    }

    private static JsonObject addBody(Request request, NameAndId profile, boolean alreadyWhitelisted,
                                      boolean whitelistEnabled) {
        JsonObject body = baseBody("add", request);
        body.addProperty("success", true);
        body.addProperty("name", profile.name());
        body.addProperty("uuid", profile.id().toString());
        body.addProperty("alreadyWhitelisted", alreadyWhitelisted);
        body.addProperty("whitelistEnabled", whitelistEnabled);
        return body;
    }

    private static JsonObject baseBody(String action, Request request) {
        JsonObject body = new JsonObject();
        body.addProperty("action", action);
        body.addProperty("requestedName", request.rawName());
        body.addProperty("bedrock", request.bedrock());
        if (request.bedrock()) {
            body.addProperty("gamertag", request.gamertag());
        }
        return body;
    }

    private UserWhiteList whitelist() {
        MinecraftServer current = this.server;
        if (current == null) {
            throw new ApiException(503, "server_unavailable", "Minecraft server is not running");
        }
        return current.getPlayerList().getWhiteList();
    }

    private boolean whitelistEnabled() {
        MinecraftServer current = this.server;
        return current != null && current.isUsingWhitelist();
    }

    private <T> T callOnServer(Callable<T> task, String action) throws Exception {
        MinecraftServer current = this.server;
        if (current == null) {
            throw new ApiException(503, "server_unavailable", "Minecraft server is not running");
        }

        final CompletableFuture<T> future;
        try {
            future = current.submit((Supplier<T>) () -> {
                try {
                    return task.call();
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        } catch (RuntimeException e) {
            throw new ApiException(503, "server_unavailable", "Minecraft server is not accepting tasks");
        }

        try {
            return future.get(SERVER_TASK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new ApiException(503, "server_busy", "Minecraft server did not process the request in time");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(503, "interrupted", "Request interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ApiException apiException) {
                throw apiException;
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new RuntimeException(cause);
        }
    }

    private static Map<String, String> parseParams(HttpExchange exchange) throws IOException, ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        String rawQuery = exchange.getRequestURI().getRawQuery();
        if (rawQuery != null && !rawQuery.isEmpty()) {
            parseForm(rawQuery, params);
        }

        if ("POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES);
            if (body.length > 0) {
                String contentType = Optional.ofNullable(exchange.getRequestHeaders().getFirst("Content-Type"))
                        .orElse("").toLowerCase(Locale.ROOT);
                String text = new String(body, StandardCharsets.UTF_8);
                if (contentType.contains("application/json") || text.trim().startsWith("{")) {
                    try {
                        JsonElement element = JsonParser.parseString(text);
                        if (!element.isJsonObject()) {
                            throw new ApiException(400, "invalid_json", "The JSON body must be an object");
                        }
                        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                            if (entry.getValue().isJsonPrimitive()) {
                                params.put(entry.getKey(), entry.getValue().getAsString());
                            }
                        }
                    } catch (ApiException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new ApiException(400, "invalid_json", "Could not parse JSON body: " + e.getMessage());
                    }
                } else if (contentType.contains("application/x-www-form-urlencoded")) {
                    parseForm(text, params);
                } else {
                    throw new ApiException(415, "unsupported_media_type",
                            "POST body must be application/json or application/x-www-form-urlencoded");
                }
            }
        }

        return params;
    }

    private static void parseForm(String encoded, Map<String, String> out) {
        for (String pair : encoded.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int index = pair.indexOf('=');
            String name = index >= 0 ? pair.substring(0, index) : pair;
            String value = index >= 0 ? pair.substring(index + 1) : "";
            try {
                out.put(URLDecoder.decode(name, StandardCharsets.UTF_8), URLDecoder.decode(value, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static Request buildRequest(String name, boolean bedrock, UUID uuid, Config config) {
        String prefix = config.prefix();
        String gamertag = name;
        if (bedrock && gamertag.startsWith(prefix)) {
            gamertag = gamertag.substring(prefix.length());
        }
        if (bedrock && gamertag.isEmpty()) {
            throw new ApiException(400, "invalid_name", "Bedrock gamertag cannot be empty");
        }
        if (bedrock && gamertag.length() > 16) {
            throw new ApiException(400, "invalid_name", "Bedrock gamertag is too long (max 16 characters)");
        }
        if (!bedrock && !StringUtil.isValidPlayerName(name)) {
            throw new ApiException(400, "invalid_name",
                    "Java player names must be 1-16 printable ASCII characters without spaces");
        }

        String finalName = bedrock
                ? prefix + (config.bedrockReplaceSpaces ? gamertag.replace(' ', '_') : gamertag)
                : name;
        if (finalName.length() > 64) {
            throw new ApiException(400, "invalid_name", "Whitelist name is too long (max 64 characters)");
        }
        return new Request(finalName, name, gamertag, bedrock, uuid);
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank()) {
            throw new ApiException(400, "missing_name", "The 'name' parameter is required");
        }
        if (name.length() > 64) {
            throw new ApiException(400, "invalid_name", "The 'name' parameter is too long (max 64 characters)");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                throw new ApiException(400, "invalid_name", "The 'name' parameter contains control characters");
            }
        }
    }

    private static UUID parseUuid(String raw) {
        String hex = raw.trim().replace("-", "");
        if (hex.length() != 32) {
            return null;
        }
        String dashed = hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-"
                + hex.substring(16, 20) + "-" + hex.substring(20);
        try {
            return UUID.fromString(dashed);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean keyMatches(String provided) {
        if (provided == null) {
            return false;
        }
        byte[] expected = WhitelistApiMod.config().apiKey.getBytes(StandardCharsets.UTF_8);
        byte[] actual = provided.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private static JsonObject error(String code, String message) {
        JsonObject body = new JsonObject();
        body.addProperty("success", false);
        body.addProperty("error", code);
        body.addProperty("message", message);
        return body;
    }

    private static void respond(HttpExchange exchange, int status, JsonObject body) throws IOException {
        byte[] bytes = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private record Request(String name, String rawName, String gamertag, boolean bedrock, UUID uuid) {
    }

    private record ApiResponse(int status, JsonObject body) {
    }
}
