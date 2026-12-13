package com.cnamfoc.whitelistapi;

import net.fabricmc.api.ModInitializer;

public class WhitelistApiMod implements ModInitializer {
    public static final String MOD_ID = "whitelistapi";
    public static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(MOD_ID);

    private static Config config;

    @Override
    public void onInitialize() {
        config = Config.load();
        LOGGER.info("Whitelist API configured on {}:{}", config.bindAddress, config.port);
    }

    public static Config config() {
        if (config == null) {
            config = Config.load();
        }
        return config;
    }
}
