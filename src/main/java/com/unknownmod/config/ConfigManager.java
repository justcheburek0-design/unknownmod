package com.unknownmod.config;

import com.unknownmod.UnknownMod;
import com.unknownmod.util.SkinFetcher;
import com.unknownmod.util.DebugMessenger;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;

public class ConfigManager {
    private static UnknownConfig config = new UnknownConfig();
    private static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir().resolve("unknown");
    private static final Path CONFIG_PATH = CONFIG_DIR.resolve("config.yml");

    private static final YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
            .path(CONFIG_PATH)
            .nodeStyle(NodeStyle.BLOCK)
            .build();

    public static boolean load() {
        UnknownConfig previous = config;
        try {
            boolean configExisted = Files.exists(CONFIG_PATH);
            CommentedConfigurationNode root = loader.load();
            config = root.get(UnknownConfig.class);

            if (config == null) {
                config = new UnknownConfig();
            }
            validate(config);

            boolean migratedSkin = normalizeAnonymousSkin(root, config);
            // Normalize valid configs on every load so newly introduced defaults are materialized.
            if (!save()) {
                throw new IllegalStateException("Failed to persist normalized config");
            }
            DebugMessenger.debug(null, "[config] loaded and normalized from " + CONFIG_PATH
                    + "; existed=" + configExisted + ", migratedSkin=" + migratedSkin + ".");
            return true;
        } catch (Exception e) {
            config = previous;
            UnknownMod.LOGGER.error("Failed to load config from " + CONFIG_PATH, e);
            preserveInvalidConfig();
            return false;
        }
    }

    public static boolean save() {
        try {
            Files.createDirectories(CONFIG_DIR);
            Path tempPath = CONFIG_PATH.resolveSibling("config.yml.tmp");
            YamlConfigurationLoader tempLoader = YamlConfigurationLoader.builder()
                    .path(tempPath)
                    .nodeStyle(NodeStyle.BLOCK)
                    .build();
            CommentedConfigurationNode root = tempLoader.createNode();
            root.set(UnknownConfig.class, config);
            root.node("client", "required").set(config.client.required);
            root.node("client", "protocol-version").set(config.client.protocolVersion);
            root.node("ping", "displayed-online").set(config.ping.displayedOnline);
            root.node("ping", "displayed-max").set(config.ping.displayedMax);
            root.node("ping", "hide-sample").set(config.ping.hideSample);
            tempLoader.save(root);
            try {
                Files.move(tempPath, CONFIG_PATH, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(tempPath, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING);
            }
            DebugMessenger.debug(null, "[config] saved to " + CONFIG_PATH + ".");
            return true;
        } catch (Exception e) {
            UnknownMod.LOGGER.error("Failed to save config to " + CONFIG_PATH, e);
            return false;
        }
    }

    public static UnknownConfig getConfig() {
        return config;
    }

    private static void validate(UnknownConfig value) {
        if (value.anonymous == null || value.anonymous.name == null || value.anonymous.name.isBlank()) {
            throw new IllegalArgumentException("anonymous.name must not be blank");
        }
        if (value.revelation == null || value.revelation.intervalHours < 1
                || value.revelation.durationMinutes < 1 || value.revelation.minPlayers < 1
                || value.revelation.warningMinutes < 0) {
            throw new IllegalArgumentException("invalid revelation timing or player limits");
        }
        if (value.ping == null || value.ping.displayedMax < 1 || value.ping.displayedOnline < 0
                || value.ping.displayedOnline > value.ping.displayedMax) {
            throw new IllegalArgumentException("ping must satisfy 0 <= displayed-online <= displayed-max");
        }
        if (value.client == null || value.client.protocolVersion < 1) {
            throw new IllegalArgumentException("client.protocol-version must be positive");
        }
        if (value.bypass == null || value.bypass.players == null) {
            throw new IllegalArgumentException("bypass.players must not be null");
        }
        value.bypass.players = value.bypass.players.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .distinct()
                .toList();
    }

    private static void preserveInvalidConfig() {
        if (!Files.exists(CONFIG_PATH)) {
            return;
        }
        Path copy = CONFIG_PATH.resolveSibling("config.invalid-" + Instant.now().toEpochMilli() + ".yml");
        try {
            Files.copy(CONFIG_PATH, copy, StandardCopyOption.COPY_ATTRIBUTES);
            UnknownMod.LOGGER.warn("Invalid config preserved at {}", copy);
        } catch (Exception copyError) {
            UnknownMod.LOGGER.error("Failed to preserve invalid config", copyError);
        }
    }

    private static final java.util.Set<String> HARDCODED_BYPASS = java.util.Set.of("bot1", "bot2");

    public static boolean isBypassed(String username) {
        if (username == null) return false;
        // Strip connection info suffix (some MC versions append " (/ip:port)" to getUserName())
        int spaceIdx = username.indexOf(' ');
        if (spaceIdx > 0) {
            username = username.substring(0, spaceIdx);
        }
        var cfgBypass = config.bypass;
        if (cfgBypass != null && cfgBypass.players != null) {
            for (String p : cfgBypass.players) {
                if (p.equalsIgnoreCase(username)) return true;
            }
        }
        // hardcoded fallback
        for (String p : HARDCODED_BYPASS) {
            if (p.equalsIgnoreCase(username)) return true;
        }
        return false;
    }

    private static boolean normalizeAnonymousSkin(CommentedConfigurationNode root, UnknownConfig config) {
        if (config == null || config.anonymous == null || config.anonymous.skin == null) {
            DebugMessenger.debug(null, "[config] anonymous skin normalization skipped: config or skin section missing.");
            return false;
        }

        UnknownConfig.SkinSettings skin = config.anonymous.skin;
        boolean hasCachedTexture = skin.texture != null && !skin.texture.isBlank()
                && skin.signature != null && !skin.signature.isBlank();

        if (hasCachedTexture) {
            DebugMessenger.debug(null, "[config] anonymous skin already has cached texture/signature; no migration needed.");
            return false;
        }

        String type = readLegacyString(root, "anonymous", "skin", "type");
        String nickname = readLegacyString(root, "anonymous", "skin", "nickname");
        DebugMessenger.debug(null, "[config] legacy skin data detected: type='" + type + "', nickname='" + nickname + "'.");
        if (("skin".equalsIgnoreCase(type) || "nickname".equalsIgnoreCase(type))
                && nickname != null && !nickname.isBlank()) {
            SkinFetcher.SkinData resolved = SkinFetcher.fetchTexturesByNickname(nickname);
            if (resolved != null && !resolved.value.isBlank() && !resolved.signature.isBlank()) {
                skin.texture = resolved.value;
                skin.signature = resolved.signature;
                DebugMessenger.debug(null, "[config] legacy anonymous skin migrated from nickname '" + nickname + "'; valueLen=" + resolved.value.length() + ", signatureLen=" + resolved.signature.length() + ".");
                return true;
            }

            DebugMessenger.debug(null, "[config] legacy anonymous skin migration failed for nickname '" + nickname + "'.");
        }

        return false;
    }

    private static String readLegacyString(CommentedConfigurationNode root, String... path) {
        CommentedConfigurationNode node = root;
        for (String segment : path) {
            if (node == null) {
                return "";
            }
            node = node.node(segment);
        }

        if (node == null || node.virtual()) {
            return "";
        }

        String value = node.getString();
        return value == null ? "" : value;
    }
}
