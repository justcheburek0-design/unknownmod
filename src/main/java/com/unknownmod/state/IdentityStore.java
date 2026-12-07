package com.unknownmod.state;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import net.fabricmc.loader.api.FabricLoader;
import com.unknownmod.UnknownMod;

public final class IdentityStore {
    private static final int MAX_STORED_PROFILES = 500;
    private static final ConcurrentMap<UUID, GameProfile> ORIGINAL_PROFILES = new ConcurrentHashMap<>();
    private static final Path STORE_PATH = FabricLoader.getInstance().getConfigDir().resolve("unknown/identities.tsv");

    private IdentityStore() {
    }

    public static void remember(GameProfile profile) {
        if (profile == null || profile.id() == null) {
            return;
        }

        // Evict oldest entries if capacity exceeded
        if (ORIGINAL_PROFILES.size() >= MAX_STORED_PROFILES && !ORIGINAL_PROFILES.containsKey(profile.id())) {
            // Remove one arbitrary entry to make room (ConcurrentHashMap doesn't maintain order,
            // but this prevents unbounded growth)
            ORIGINAL_PROFILES.keySet().stream().findFirst().ifPresent(ORIGINAL_PROFILES::remove);
        }

        if (ORIGINAL_PROFILES.putIfAbsent(profile.id(), copy(profile)) == null) {
            save();
        }
    }

    public static void forget(UUID uuid) {
        if (uuid != null) {
            ORIGINAL_PROFILES.remove(uuid);
        }
    }

    public static Optional<GameProfile> get(UUID uuid) {
        GameProfile profile = ORIGINAL_PROFILES.get(uuid);
        return profile == null ? Optional.empty() : Optional.of(copy(profile));
    }

    public static Optional<String> getOriginalName(UUID uuid) {
        GameProfile profile = ORIGINAL_PROFILES.get(uuid);
        if (profile == null || profile.name() == null || profile.name().isBlank()) {
            return Optional.empty();
        }

        return Optional.of(profile.name());
    }

    public static Optional<ServerPlayer> findOnlinePlayerByOriginalName(MinecraftServer server, String name) {
        if (server == null || name == null || name.isBlank()) {
            return Optional.empty();
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            GameProfile profile = ORIGINAL_PROFILES.get(player.getUUID());
            String originalName = profile == null ? player.getGameProfile().name() : profile.name();
            if (originalName != null && originalName.equalsIgnoreCase(name)) {
                return Optional.of(player);
            }
        }

        return Optional.empty();
    }

    public static List<String> getKnownPlayerNames(MinecraftServer server) {
        List<String> names = new ArrayList<>();
        if (server == null) {
            return names;
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            GameProfile profile = ORIGINAL_PROFILES.get(player.getUUID());
            String originalName = profile == null ? player.getGameProfile().name() : profile.name();
            if (originalName != null && !originalName.isBlank()) {
                names.add(originalName);
            }
        }

        return names;
    }

    public static int size() {
        return ORIGINAL_PROFILES.size();
    }

    public static synchronized void load() {
        if (!Files.exists(STORE_PATH)) {
            save();
            return;
        }
        try {
            for (String line : Files.readAllLines(STORE_PATH, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] fields = line.split("\\t", -1);
                if (fields.length < 2) continue;
                UUID uuid = UUID.fromString(fields[0]);
                String name = decode(fields[1]);
                Multimap<String, Property> storedProperties = HashMultimap.create();
                if (fields.length >= 4 && !fields[2].isEmpty()) {
                    String value = decode(fields[2]);
                    String signature = fields[3].isEmpty() ? null : decode(fields[3]);
                    storedProperties.put("textures", signature == null
                            ? new Property("textures", value)
                            : new Property("textures", value, signature));
                }
                ORIGINAL_PROFILES.put(uuid, new GameProfile(uuid, name, new PropertyMap(storedProperties)));
            }
            UnknownMod.LOGGER.info("Loaded {} persistent identities", ORIGINAL_PROFILES.size());
        } catch (Exception e) {
            UnknownMod.LOGGER.error("Failed to load persistent identities from " + STORE_PATH, e);
        }
    }

    public static synchronized void save() {
        try {
            Files.createDirectories(STORE_PATH.getParent());
            Path temp = STORE_PATH.resolveSibling(STORE_PATH.getFileName() + ".tmp");
            List<String> lines = new ArrayList<>();
            lines.add("# uuid\\tname(base64)\\ttexture(base64)\\tsignature(base64)");
            ORIGINAL_PROFILES.values().stream()
                    .sorted(java.util.Comparator.comparing(profile -> profile.id().toString()))
                    .forEach(profile -> {
                        Property texture = profile.properties().get("textures").stream().findFirst().orElse(null);
                        lines.add(profile.id() + "\t" + encode(profile.name()) + "\t"
                                + (texture == null ? "" : encode(texture.value())) + "\t"
                                + (texture == null || texture.signature() == null ? "" : encode(texture.signature())));
                    });
            Files.write(temp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(temp, STORE_PATH, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temp, STORE_PATH, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            UnknownMod.LOGGER.error("Failed to save persistent identities to " + STORE_PATH, e);
        }
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private static GameProfile copy(GameProfile profile) {
        Multimap<String, Property> multimap = HashMultimap.create();
        for (var entry : profile.properties().entries()) {
            multimap.put(entry.getKey(), entry.getValue());
        }
        return new GameProfile(profile.id(), profile.name(), new PropertyMap(multimap));
    }
}
