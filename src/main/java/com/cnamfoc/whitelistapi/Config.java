package com.cnamfoc.whitelistapi;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Locale;
import net.fabricmc.loader.api.FabricLoader;

public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String FILE_NAME = "whitelist-api.json";

    public String apiKey = "";
    public String bindAddress = "0.0.0.0";
    public int port = 8765;
    public String bedrockPrefix = "_";
    public boolean bedrockReplaceSpaces = true;
    public String bedrockXuidApi = "https://api.geysermc.org";
    public int bedrockLookupTimeoutMs = 8000;

    public static Config load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        Config config = null;

        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                config = GSON.fromJson(reader, Config.class);
            } catch (Exception e) {
                WhitelistApiMod.LOGGER.warn("Failed to read {}, regenerating defaults", path, e);
            }
        }

        boolean dirty = false;
        if (config == null) {
            config = new Config();
            config.apiKey = randomKey();
            dirty = true;
            WhitelistApiMod.LOGGER.warn("Generated a new API key: {} (stored in {})", config.apiKey, path);
        }

        if (!isValidKey(config.apiKey)) {
            config.apiKey = randomKey();
            dirty = true;
            WhitelistApiMod.LOGGER.warn("Invalid apiKey in config (expected 8 hex chars), generated: {}", config.apiKey);
        }

        if (config.bindAddress == null || config.bindAddress.isBlank()) {
            config.bindAddress = "0.0.0.0";
            dirty = true;
        }
        if (config.port < 1 || config.port > 65535) {
            config.port = 8765;
            dirty = true;
        }
        if (config.bedrockPrefix == null) {
            config.bedrockPrefix = "_";
            dirty = true;
        }
        if (config.bedrockXuidApi == null || config.bedrockXuidApi.isBlank()) {
            config.bedrockXuidApi = "https://api.geysermc.org";
            dirty = true;
        }
        if (config.bedrockLookupTimeoutMs < 1000) {
            config.bedrockLookupTimeoutMs = 8000;
            dirty = true;
        }

        if (dirty || !Files.exists(path)) {
            try {
                Files.createDirectories(path.getParent());
                try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                    GSON.toJson(config, writer);
                }
            } catch (IOException e) {
                WhitelistApiMod.LOGGER.error("Failed to write {}", path, e);
            }
        }

        return config;
    }

    public static boolean isValidKey(String key) {
        return key != null && key.matches("[0-9a-fA-F]{8}");
    }

    public static String randomKey() {
        byte[] bytes = new byte[4];
        RANDOM.nextBytes(bytes);
        return String.format(Locale.ROOT, "%02x%02x%02x%02x", bytes[0], bytes[1], bytes[2], bytes[3]);
    }

    public String prefix() {
        return bedrockPrefix == null || bedrockPrefix.isEmpty() ? "_" : bedrockPrefix;
    }
}
