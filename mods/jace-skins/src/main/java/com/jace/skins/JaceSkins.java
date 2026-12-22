package com.jace.skins;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.Settings;
import com.jace.core.commands.JCmd;
import com.jace.core.data.PlayerData;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * /skin: wear any player's skin (from Mojang, or copied from someone online), /skin reset puts your own back.
 * The chosen skin is saved and put back on every join. After /nick (from any plugin) the player is asked
 * whether they want a new skin too: clickable Yes / No / Don't ask again in chat, or a form for Bedrock players.
 */
public final class JaceSkins extends JavaPlugin implements Listener {
    /** A skin as Minecraft stores it: the signed "textures" property, and whose skin it was. */
    record Skin(String from, String value, String signature) {}

    /** Someone who clicked Yes and is about to type a name in chat. */
    private record Typing(UUID target, long until) {}

    /** What a nickname looked like before a /nick command, to see whether it really changed. */
    private record Snap(String nick, String display) {}

    static final Pattern JAVA_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    static final String SETTING = "skin_after_nick";

    private final Map<UUID, Skin> chosen = new ConcurrentHashMap<>();
    /** Each player's own skin, from when they joined. */
    private final Map<UUID, Skin> own = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastChange = new HashMap<>();
    private final Map<UUID, Typing> typing = new ConcurrentHashMap<>();
    private final Set<String> nickCommands = new HashSet<>();
    private File dataFile;
    private Bedrock bedrock;
    private Nicks nicks;
    private static JaceSkins instance;

    /** For other plugins: when this player's /nick nickname started (epoch ms), or 0 if they have none. */
    public static long nickSince(UUID player) {
        return instance == null || instance.nicks == null ? 0 : instance.nicks.since(player);
    }

    /** /skin is for MVP-Jace+ and up (or anyone with jaceskins.use). */
    boolean canSkin(Player p) {
        return p.hasPermission("jaceskins.use") || Ranks.atLeast(p, getConfig().getString("ranks.skin"), getLogger());
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        for (String c : getConfig().getStringList("ask-after-nick.commands")) nickCommands.add(c.toLowerCase(Locale.ROOT).replace("/", ""));
        dataFile = new File(getDataFolder(), "skins.yml");
        load();
        if (getServer().getPluginManager().getPlugin("floodgate") != null) {
            try {
                bedrock = new Bedrock(this);
            } catch (Throwable t) {
                getLogger().warning("Floodgate is here but its forms couldn't be used, so Bedrock players get chat messages instead: " + t);
            }
        }
        Settings.add(SETTING, "General", Material.PLAYER_HEAD, "Skin after /nick",
                "Ask if you want a new skin when you change your nickname", "on", "off");
        nicks = new Nicks(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(nicks, this);
        JaceCore.get().registerCommands(this, List.of(nicks.command(), JCmd.of("skin", "Wear any player's skin (/skin help)").aliases("skins").perm("jaceskins.command.skin")
                .run(this::command).complete((s, a) -> {
                    if (a.length == 1) {
                        List<String> l = new ArrayList<>(List.of("reset", "help"));
                        for (Player p : Bukkit.getOnlinePlayers()) l.add(p.getName());
                        return JCmd.filter(l, a[0]);
                    }
                    if (a.length == 2 && s.hasPermission("jaceskins.others")) return JCmd.filter(JCmd.onlineNames(s), a[1]);
                    return List.of();
                })));
        getLogger().info("Jace Skins is ready (" + chosen.size() + " saved skins, " + nicks.count() + " nicknames" + (bedrock != null ? ", Bedrock forms on" : "") + ").");
    }

    // ---------------------------------------------------------------- /skin

    private void command(CommandSender s, String[] a) {
        Player self = s instanceof Player p ? p : null;
        if (self != null && !canSkin(self) && !self.hasPermission("jaceskins.others")) { Msg.error(s, "/skin is for MVP-Jace+ and higher."); return; }
        if (a.length == 0 || a[0].equalsIgnoreCase("help")) { help(s); return; }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "reset" -> {
                Player t = target(s, a.length >= 2 ? a[1] : null);
                if (t != null) reset(s, t);
            }
            case "choose" -> {
                if (self == null) return;
                Player t = target(s, a.length >= 2 ? a[1] : null);
                if (t != null) askForName(self, t, null);
            }
            case "no" -> Msg.send(s, "<gray>Okay, the skin stays the same.");
            case "never" -> {
                if (self == null) return;
                Settings.set(self, SETTING, "off");
                Msg.ok(self, "You won't be asked about skins after /nick anymore. <gray>(Turn it back on in /settings or with /skin ask on)");
            }
            case "ask" -> {
                if (self == null) return;
                if (a.length < 2 || !(a[1].equalsIgnoreCase("on") || a[1].equalsIgnoreCase("off"))) {
                    Msg.send(self, "<gray>Asking about a skin after /nick is <white>" + (askOn(self) ? "on" : "off") + "</white>. /skin ask on|off");
                    return;
                }
                boolean on = a[1].equalsIgnoreCase("on");
                Settings.set(self, SETTING, on ? "on" : "off");
                Msg.ok(self, on ? "You'll be asked about a new skin when you change your nickname." : "You won't be asked about skins after /nick anymore.");
            }
            default -> {
                Player t = target(s, a.length >= 2 ? a[1] : null);
                if (t != null) change(s, t, a[0]);
            }
        }
    }

    private void help(CommandSender s) {
        Msg.send(s, "<gold><bold>Jace Skins</bold>");
        Msg.raw(s, "<dark_gray>- <white>/skin <player></white> <gray>wear that player's skin");
        Msg.raw(s, "<dark_gray>- <white>/skin reset</white> <gray>put your own skin back");
        Msg.raw(s, "<dark_gray>- <white>/skin ask on|off</white> <gray>get asked about a skin when you use /nick");
        if (s.hasPermission("jaceskins.others")) Msg.raw(s, "<dark_gray>- <white>/skin <player> <who></white> <gray>or <white>/skin reset <who></white> <gray>for someone else");
        if (s instanceof Player p) {
            Skin c = chosen.get(p.getUniqueId());
            Msg.raw(s, "<gray>You're wearing <white>" + (c == null ? "your own skin" : Msg.MM.escapeTags(c.from()) + "'s skin") + "</white>.");
        }
    }

    /** Who a command is for: the sender, or (with jaceskins.others) someone else who's online. */
    private Player target(CommandSender s, String name) {
        if (name == null) {
            if (s instanceof Player p) return p;
            Msg.error(s, "Say who: /skin <player> <who>");
            return null;
        }
        Player t = Bukkit.getPlayerExact(name);
        if (t == null) t = Bukkit.getPlayer(name);
        if (t == null) { Msg.error(s, Msg.MM.escapeTags(name) + " isn't online."); return null; }
        if (!t.equals(s) && !s.hasPermission("jaceskins.others")) { Msg.error(s, "You can only change your own skin."); return null; }
        return t;
    }

    /** Puts the skin of the player called {@code name} on {@code t}. */
    void change(CommandSender by, Player t, String name) {
        name = name.trim();
        getLogger().info("Changing " + nicks.realName(t) + "'s skin to " + name + "'s.");
        // Someone online: copy the skin they have now (this also works for Bedrock players' skins).
        // Someone nicked as that name isn't really them, so their skin is looked up at Mojang instead.
        Player online = Bukkit.getPlayerExact(name);
        if (online != null && !online.equals(t) && nicks.nickOf(online.getUniqueId()) == null) {
            Skin s = texturesOf(online);
            if (s != null) {
                if (!cooldownOk(by, t)) return;
                apply(by, t, new Skin(online.getName(), s.value(), s.signature()));
                return;
            }
        }
        if (!JAVA_NAME.matcher(name).matches()) {
            Msg.error(by, Msg.MM.escapeTags(name) + " isn't a Java player name (letters, numbers and _, up to 16).");
            return;
        }
        if (!cooldownOk(by, t)) return;
        String lookup = name;
        boolean nickTaken = online != null && nicks.nickOf(online.getUniqueId()) != null;
        Msg.send(by, "<gray>Getting <white>" + lookup + "</white>'s skin...");
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            Skin found = null;
            String error = null;
            boolean mojangAnswered = false;
            // Ask Mojang first: the server's own lookup can hand back the skin of someone online who is only
            // nicked as that name, and comes back empty in offline mode.
            try {
                found = fromMojang(lookup);
                mojangAnswered = true;
            } catch (Exception e) {
                error = e.getMessage();
            }
            if (!mojangAnswered && !nickTaken) {
                try {
                    PlayerProfile prof = Bukkit.createProfile(lookup);
                    // true, true: look the name up at Mojang even if the server were in offline mode.
                    if (prof.complete(true, true)) {
                        for (ProfileProperty pr : prof.getProperties()) {
                            if (pr.getName().equals("textures")) {
                                found = new Skin(prof.getName() != null ? prof.getName() : lookup, pr.getValue(), pr.getSignature());
                            }
                        }
                    }
                    if (found != null) error = null;
                } catch (Exception e) {
                    if (error == null) error = e.getMessage();
                }
            }
            Skin result = found;
            String err = error;
            Bukkit.getScheduler().runTask(this, () -> {
                if (result == null) {
                    if (err != null) getLogger().warning("Couldn't get " + lookup + "'s skin from Mojang: " + err);
                    else getLogger().info("Mojang has no Java player called " + lookup + ".");
                    lastChange.remove(t.getUniqueId());
                    Msg.error(by, "Couldn't find a Java player called <white>" + lookup + "</white>. Check the spelling" + (err != null ? ", or try again in a minute." : "."));
                    return;
                }
                if (!t.isOnline()) return;
                apply(by, t, result);
            });
        });
    }

    private static final java.net.http.HttpClient HTTP = java.net.http.HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(8)).build();

    /** Looks a Java player's skin up at Mojang: name to id, then id to the signed skin. Null if nobody has that name. */
    private static Skin fromMojang(String name) throws Exception {
        String a = get("https://api.mojang.com/users/profiles/minecraft/" + name);
        if (a == null) return null;
        com.google.gson.JsonObject who = com.google.gson.JsonParser.parseString(a).getAsJsonObject();
        if (!who.has("id")) return null;
        String b = get("https://sessionserver.mojang.com/session/minecraft/profile/" + who.get("id").getAsString() + "?unsigned=false");
        if (b == null) return null;
        com.google.gson.JsonObject prof = com.google.gson.JsonParser.parseString(b).getAsJsonObject();
        String real = prof.has("name") ? prof.get("name").getAsString() : name;
        for (var el : prof.getAsJsonArray("properties")) {
            com.google.gson.JsonObject pr = el.getAsJsonObject();
            if (pr.get("name").getAsString().equals("textures"))
                return new Skin(real, pr.get("value").getAsString(), pr.has("signature") ? pr.get("signature").getAsString() : null);
        }
        return null;
    }

    private static String get(String url) throws Exception {
        var res = HTTP.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).timeout(java.time.Duration.ofSeconds(10))
                .header("User-Agent", "JaceSkins").GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 204 || res.statusCode() == 404) return null;
        if (res.statusCode() != 200) throw new IOException("Mojang answered " + res.statusCode());
        return res.body();
    }

    private boolean cooldownOk(CommandSender by, Player t) {
        if (by.hasPermission("jaceskins.nocooldown")) return true;
        long wait = getConfig().getLong("cooldown-seconds", 10) * 1000L;
        long now = System.currentTimeMillis();
        Long last = lastChange.get(t.getUniqueId());
        if (last != null && now - last < wait) {
            getLogger().info(nicks.realName(t) + " has to wait before changing skins again.");
            Msg.error(by, "Wait " + Math.max(1, (wait - (now - last) + 999) / 1000) + " more seconds before changing skins again.");
            return false;
        }
        lastChange.put(t.getUniqueId(), now);
        return true;
    }

    private void apply(CommandSender by, Player t, Skin s) {
        own.putIfAbsent(t.getUniqueId(), Objects.requireNonNullElse(texturesOf(t), new Skin(t.getName(), "", null)));
        chosen.put(t.getUniqueId(), s);
        save();
        setTextures(t, s);
        String from = Msg.MM.escapeTags(s.from());
        if (by.equals(t)) Msg.ok(t, "You're wearing <white>" + from + "</white>'s skin now. <gray>(/skin reset to go back)");
        else {
            Msg.ok(by, "<white>" + t.getName() + "</white> is wearing <white>" + from + "</white>'s skin now.");
            Msg.ok(t, "You're wearing <white>" + from + "</white>'s skin now. <gray>(/skin reset to go back)");
        }
        if (bedrock != null && bedrock.is(t)) Msg.send(t, "<gray>Java players see the new skin. Bedrock always shows you your own.");
    }

    private void reset(CommandSender by, Player t) {
        if (chosen.remove(t.getUniqueId()) == null) {
            Msg.send(by, by.equals(t) ? "<gray>You're already wearing your own skin." : "<gray>" + t.getName() + " is already wearing their own skin.");
            return;
        }
        save();
        Skin mine = own.get(t.getUniqueId());
        setTextures(t, mine == null || mine.value().isEmpty() ? null : mine);
        String note = mine == null || mine.value().isEmpty() ? " <gray>(it shows again next time they join)" : "";
        if (by.equals(t)) Msg.ok(t, "You're wearing your own skin again." + note.replace("they join", "you join"));
        else {
            Msg.ok(by, "<white>" + t.getName() + "</white> is wearing their own skin again." + note);
            Msg.ok(t, "You're wearing your own skin again." + note.replace("they join", "you join"));
        }
    }

    static Skin texturesOf(Player p) {
        for (ProfileProperty pr : p.getPlayerProfile().getProperties()) {
            if (pr.getName().equals("textures")) return new Skin(p.getName(), pr.getValue(), pr.getSignature());
        }
        return null;
    }

    /** Changes what everyone (the player too) sees. Paper sends the player again to everyone who can see them. */
    static void setTextures(Player p, Skin s) {
        PlayerProfile pp = p.getPlayerProfile();
        pp.removeProperty("textures");
        if (s != null) pp.setProperty(new ProfileProperty("textures", s.value(), s.signature()));
        p.setPlayerProfile(pp);
    }

    private static boolean same(Skin a, Skin b) {
        return a != null && b != null && a.value().equals(b.value());
    }

    // ---------------------------------------------------------------- joining: put the saved skin back

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        PlayerProfile pp = e.getPlayerProfile();
        for (ProfileProperty pr : pp.getProperties()) {
            if (pr.getName().equals("textures")) own.put(e.getUniqueId(), new Skin(e.getName(), pr.getValue(), pr.getSignature()));
        }
        Skin c = chosen.get(e.getUniqueId());
        if (c == null) return;
        pp.removeProperty("textures");
        pp.setProperty(new ProfileProperty("textures", c.value(), c.signature()));
        e.setPlayerProfile(pp);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!chosen.containsKey(p.getUniqueId())) return;
        // Usually already on from joining. Bedrock players get their skin from Floodgate a moment later,
        // so check again after that and keep their own one for /skin reset.
        long[] when = bedrock != null && bedrock.is(p) ? new long[] {2, 60, 200} : new long[] {2};
        for (long t : when) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                Skin c = chosen.get(p.getUniqueId());
                if (!p.isOnline() || c == null) return;
                Skin now = texturesOf(p);
                if (same(now, c)) return;
                if (now != null) own.put(p.getUniqueId(), now);
                setTextures(p, c);
            }, t);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        typing.remove(e.getPlayer().getUniqueId());
    }

    // ---------------------------------------------------------------- asking after /nick

    boolean askOn(Player p) {
        return !"off".equals(Settings.get(p, SETTING));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!getConfig().getBoolean("ask-after-nick.enabled", true)) return;
        String[] parts = e.getMessage().substring(1).trim().split("\\s+");
        if (parts.length == 0 || parts[0].isEmpty()) return;
        String label = parts[0].toLowerCase(Locale.ROOT);
        if (label.contains(":")) label = label.substring(label.indexOf(':') + 1);
        if (!nickCommands.contains(label)) return;
        Player p = e.getPlayer();
        // "/nick <player> <nickname>" from staff changes someone else's nickname.
        Player who = p;
        if (parts.length >= 3) {
            Player other = Bukkit.getPlayerExact(parts[1]);
            if (other != null) who = other;
        }
        Player subject = who;
        Snap before = snap(subject);
        boolean[] asked = {false};
        // The nickname plugin runs the command right after this; look a moment later whether it changed.
        for (long t : new long[] {2, 20}) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (asked[0] || !p.isOnline() || !subject.isOnline()) return;
                Snap after = snap(subject);
                if (after.equals(before)) return;
                asked[0] = true;
                String nick = after.nick() != null ? after.nick() : after.display();
                boolean reset = after.nick() == null && (before.nick() != null || after.display().equals(subject.getName()));
                if (reset || nick.isBlank()) return;
                ask(p, subject, nick);
            }, t);
        }
    }

    private Snap snap(Player p) {
        String nick = nicks == null ? null : nicks.nickOf(p.getUniqueId());
        if (nick == null) try {
            PlayerData d = JaceCore.get().data().get(p);
            if (d != null && d.nick != null && !d.nick.isBlank()) nick = d.nick;
        } catch (Exception ignored) {
            // no Jace nickname; the display name still shows a change
        }
        return new Snap(nick, PlainTextComponentSerializer.plainText().serialize(p.displayName()));
    }

    /** A nickname as plain text: no colors or tags. */
    static String plainNick(String nick) {
        String s = nick.replaceAll("(?i)[&§][0-9a-fk-orx]", "");
        try {
            s = PlainTextComponentSerializer.plainText().serialize(Msg.MM.deserialize(s));
        } catch (Exception ignored) {
            // not MiniMessage
        }
        return s.trim();
    }

    void ask(Player asker, Player subject, String nick) {
        boolean self = asker.equals(subject);
        if (self ? !canSkin(asker) : !asker.hasPermission("jaceskins.others")) return;
        if (self && !askOn(asker)) return;
        String plain = plainNick(nick);
        String match = JAVA_NAME.matcher(plain).matches() ? plain : null;
        getLogger().info("Asked " + nicks.realName(asker) + " if " + (self ? "they want" : nicks.realName(subject) + " gets") + " a new skin too, after /nick" + (match != null ? " (offered " + match + "'s skin)" : ""));
        if (bedrock != null && bedrock.is(asker)) {
            bedrock.ask(asker, subject, plain, match);
            return;
        }
        String forWho = self ? "" : " " + subject.getName();
        String whose = self ? "your new nickname" : subject.getName() + "'s new nickname";
        StringBuilder b = new StringBuilder("<gray>Want a new skin to go with " + Msg.MM.escapeTags(whose) + " too?</gray>  ");
        b.append(button("/skin choose" + forWho, "<green><bold>[Yes]</bold></green>", "Pick a player whose skin to wear"));
        if (match != null) b.append(" ").append(button("/skin " + match + forWho, "<aqua><bold>[Wear " + match + "'s skin]</bold></aqua>", "Wear the skin of the player called " + match));
        b.append(" ").append(button("/skin no", "<red><bold>[No]</bold></red>", "Keep the skin"));
        if (self) b.append(" ").append(button("/skin never", "<dark_gray>[Don't ask again]</dark_gray>", "Stop asking after /nick (you can turn it back on in /settings)"));
        Msg.send(asker, b.toString());
    }

    private static String button(String command, String label, String hover) {
        return "<click:run_command:'" + command + "'><hover:show_text:'<gray>" + hover + "'>" + label + "</hover></click>";
    }

    /** After Yes: the next thing they type in chat is the name (Bedrock players get a form with a text box). */
    void askForName(Player p, Player target, String suggestion) {
        if (bedrock != null && bedrock.is(p)) {
            bedrock.askForName(p, target, suggestion);
            return;
        }
        typing.put(p.getUniqueId(), new Typing(target.getUniqueId(), System.currentTimeMillis() + 60_000));
        Msg.send(p, "<gray>Type the name of the player whose skin you want in chat. <dark_gray>(or type cancel)");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        Typing t = typing.remove(p.getUniqueId());
        if (t == null || System.currentTimeMillis() > t.until()) return;
        e.setCancelled(true);
        try {
            e.viewers().clear();
        } catch (UnsupportedOperationException ignored) {
            // cancelled is enough
        }
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        String name = text.isEmpty() ? "" : text.split("\\s+")[0];
        Bukkit.getScheduler().runTask(this, () -> {
            if (!p.isOnline()) return;
            if (name.isEmpty() || name.equalsIgnoreCase("cancel")) { Msg.send(p, "<gray>Okay, the skin stays the same."); return; }
            Player target = Bukkit.getPlayer(t.target());
            if (target == null) { Msg.error(p, "They left."); return; }
            change(p, target, name);
        });
    }

    // ---------------------------------------------------------------- saved skins

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = y.getConfigurationSection("skins");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            try {
                ConfigurationSection s = sec.getConfigurationSection(k);
                if (s == null || s.getString("value") == null) continue;
                chosen.put(UUID.fromString(k), new Skin(s.getString("from", "?"), s.getString("value"), s.getString("signature")));
            } catch (IllegalArgumentException ignored) {
                // not a player id
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Skin> en : chosen.entrySet()) {
            String k = "skins." + en.getKey();
            y.set(k + ".from", en.getValue().from());
            y.set(k + ".value", en.getValue().value());
            y.set(k + ".signature", en.getValue().signature());
        }
        try {
            y.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("Couldn't save skins.yml: " + e.getMessage());
        }
    }
}
