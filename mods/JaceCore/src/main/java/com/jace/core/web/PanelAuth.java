package com.jace.core.web;

import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Panel passwords: each player's own login password, and optional passwords on single tabs.
 * Only salted PBKDF2 hashes are stored (in panel.yml), never the passwords themselves.
 * Too many wrong guesses from one address (or for one name) blocks guessing for a while.
 */
final class PanelAuth {
    static final int MIN_LENGTH = 8;
    private static final int ITERATIONS = 120_000;
    private static final int MAX_FAILS = 5;
    private static final long BLOCK_MS = 10 * 60_000L;

    private final File file;
    private final SecureRandom random = new SecureRandom();
    private final Map<UUID, String> players = new ConcurrentHashMap<>();
    private final Map<String, String> tabs = new ConcurrentHashMap<>();
    private final Map<String, long[]> fails = new ConcurrentHashMap<>();   // key -> {count, first failure time}

    PanelAuth(File file) {
        this.file = file;
        load();
    }

    void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        players.clear();
        tabs.clear();
        ConcurrentHashMap<String, String> tmp = new ConcurrentHashMap<>();
        ConfigurationSection p = y.getConfigurationSection("player-passwords");
        if (p != null) for (String k : p.getKeys(false)) {
            try { players.put(UUID.fromString(k), p.getString(k, "")); } catch (IllegalArgumentException ignore) { }
        }
        ConfigurationSection t = y.getConfigurationSection("tab-passwords");
        if (t != null) for (String k : t.getKeys(false)) tmp.put(k, t.getString(k, ""));
        tabs.putAll(tmp);
    }

    private synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(java.util.List.of(
                "Jace web panel passwords. These are one-way hashes: the real passwords can't be read from here.",
                "Delete a line to remove that password (then /jacecore reload)."));
        players.forEach((k, v) -> y.set("player-passwords." + k, v));
        tabs.forEach((k, v) -> y.set("tab-passwords." + k, v));
        try {
            file.getParentFile().mkdirs();
            y.save(file);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't save panel.yml: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- hashing

    String hash(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return "pbkdf2$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(derive(password, salt, ITERATIONS));
    }

    static boolean matches(String password, String stored) {
        if (stored == null || password == null) return false;
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !parts[0].equals("pbkdf2")) return false;
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            return MessageDigest.isEqual(expected, derive(password, salt, iterations));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        try {
            KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Null if the password is OK to use, otherwise what's wrong with it. */
    static String problem(String password) {
        if (password == null || password.length() < MIN_LENGTH) return "Use at least " + MIN_LENGTH + " characters.";
        if (password.length() > 200) return "That's too long.";
        if (password.isBlank()) return "That's only spaces.";
        return null;
    }

    // ---------------------------------------------------------------- player passwords

    boolean hasPassword(UUID id) {
        return id != null && players.containsKey(id);
    }

    void setPassword(UUID id, String password) {
        if (password == null) players.remove(id); else players.put(id, hash(password));
        save();
    }

    boolean checkPlayer(UUID id, String password) {
        return matches(password, players.get(id));
    }

    // ---------------------------------------------------------------- tab passwords

    boolean tabLocked(String tab) {
        return tabs.containsKey(tab);
    }

    java.util.Set<String> lockedTabs() {
        return java.util.Set.copyOf(tabs.keySet());
    }

    void setTabPassword(String tab, String password) {
        if (password == null) tabs.remove(tab); else tabs.put(tab, hash(password));
        save();
    }

    boolean checkTab(String tab, String password) {
        return matches(password, tabs.get(tab));
    }

    // ---------------------------------------------------------------- guessing limits

    /** True if this key (an address or a name) has guessed wrong too often lately. */
    boolean blocked(String key) {
        long[] f = fails.get(key.toLowerCase(Locale.ROOT));
        if (f == null) return false;
        if (System.currentTimeMillis() - f[1] > BLOCK_MS) {
            fails.remove(key.toLowerCase(Locale.ROOT));
            return false;
        }
        return f[0] >= MAX_FAILS;
    }

    void failed(String key) {
        fails.compute(key.toLowerCase(Locale.ROOT), (k, f) -> {
            long now = System.currentTimeMillis();
            if (f == null || now - f[1] > BLOCK_MS) return new long[] {1, now};
            f[0]++;
            return f;
        });
    }

    void succeeded(String key) {
        fails.remove(key.toLowerCase(Locale.ROOT));
    }
}
