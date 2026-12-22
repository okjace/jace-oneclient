package com.jace.trolls;

import com.jace.core.Msg;
import com.jace.worlds.Bots;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * Trolls for game bots (/trolls <bot> <troll>). Bots aren't players, so they get their own list: the ones that
 * make sense on something that can't see a screen or read chat (launching, freezing, shrinking...).
 */
final class BotTrolls {
    record BotTroll(String id, String name, String about, Consumer<Bots.Bot> run) {}

    private final JaceTrolls plugin;
    final Map<String, BotTroll> all = new LinkedHashMap<>();
    /** Things to put back per bot (its scale, its effects) and the timers still running. */
    private final Map<Bots.Bot, List<Runnable>> undo = new java.util.HashMap<>();
    private final Map<Bots.Bot, List<BukkitTask>> tasks = new java.util.HashMap<>();

    BotTrolls(JaceTrolls plugin) {
        this.plugin = plugin;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        add("launch", "Launch", "Shoots it high into the air", b -> {
            b.push(new Vector(0, 3.2, 0));
            sound(b, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH);
        });
        add("fling", "Fling", "Throws it off in a random direction", b -> {
            double angle = r.nextDouble(Math.PI * 2);
            b.push(new Vector(Math.cos(angle) * 1.6, 0.9, Math.sin(angle) * 1.6));
            sound(b, Sound.ENTITY_BREEZE_WIND_BURST);
        });
        add("freeze", "Freeze", "It can't move for 10 seconds", b -> {
            b.freeze(200);
            particles(b, Particle.SNOWFLAKE, 40);
            sound(b, Sound.BLOCK_GLASS_PLACE);
        });
        add("spin", "Spin", "Spins it around for 5 seconds", b -> {
            b.freeze(100);
            repeat(b, 2, 50, n -> {
                LivingEntity e = b.body();
                if (e == null) return;
                Location l = e.getLocation();
                l.setYaw(l.getYaw() + 50);
                e.setRotation(l.getYaw(), l.getPitch());
            });
        });
        add("dance", "Dance", "Hops around on the spot for 6 seconds", b -> {
            b.freeze(120);
            repeat(b, 10, 12, n -> {
                LivingEntity e = b.body();
                if (e == null || !e.isOnGround()) return;
                e.setVelocity(new Vector(r.nextDouble(-0.15, 0.15), 0.42, r.nextDouble(-0.15, 0.15)));
                Location l = e.getLocation();
                e.setRotation(l.getYaw() + 90, 0);
                particles(b, Particle.NOTE, 3);
            });
        });
        add("smite", "Smite", "A lightning bolt hits it", b -> smite(b.body()));
        add("fire", "On Fire", "Sets it on fire for 4 seconds", b -> {
            LivingEntity e = b.body();
            e.setFireTicks(80);
            repeat(b, 5, 16, n -> particles(b, Particle.FLAME, 6));
        });
        add("tiny", "Tiny", "Shrinks it for 20 seconds", b -> scale(b, 0.35, 400));
        add("giant", "Giant", "Makes it huge for 20 seconds", b -> scale(b, 2.5, 400));
        add("levitate", "Float Away", "It floats up for 4 seconds", b -> {
            b.freeze(80);
            effect(b, PotionEffectType.LEVITATION, 4, 1);
            effect(b, PotionEffectType.SLOW_FALLING, 10, 0);
        });
        add("slow", "Slow Motion", "Moves really slowly for 10 seconds", b -> effect(b, PotionEffectType.SLOWNESS, 10, 3));
        add("glow", "Glow", "Glows through walls for 20 seconds", b -> {
            Entity looks = b.looks();
            looks.setGlowing(true);
            if (!looks.equals(b.body())) b.body().setGlowing(true);
            later(b, 400, () -> { looks.setGlowing(false); if (b.body() != null) b.body().setGlowing(false); });
        });
        add("chickens", "Chicken Swarm", "Chickens appear all around it for 10 seconds", b -> {
            Location at = b.body().getLocation();
            List<Chicken> list = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                list.add(at.getWorld().spawn(at.clone().add(r.nextDouble(-2, 2), 0.5, r.nextDouble(-2, 2)), Chicken.class, c -> {
                    c.setPersistent(false);
                    c.getPersistentDataContainer().set(plugin.key(), org.bukkit.persistence.PersistentDataType.STRING, "troll");
                }));
            }
            sound(b, Sound.ENTITY_CHICKEN_AMBIENT);
            later(b, 200, () -> { for (Chicken c : list) c.remove(); });
        });
        add("firework", "Fireworks", "Fireworks go off all around it", b -> repeat(b, 8, 5, n -> {
            LivingEntity e = b.body();
            if (e == null) return;
            Location at = e.getLocation().add(r.nextDouble(-2, 2), 1, r.nextDouble(-2, 2));
            Firework fw = at.getWorld().spawn(at, Firework.class, f -> {
                var meta = f.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE)
                        .withColor(Color.fromRGB(r.nextInt(0xFFFFFF))).withFade(Color.WHITE).build());
                meta.setPower(0);
                f.setFireworkMeta(meta);
                f.getPersistentDataContainer().set(plugin.key(), org.bukkit.persistence.PersistentDataType.STRING, "troll");
            });
            Bukkit.getScheduler().runTaskLater(plugin, fw::detonate, 2L);
        }));
        add("heavy", "Heavy", "Falls back down hard and can't jump for 15 seconds", b -> {
            b.push(new Vector(0, -1.5, 0));
            attr(b, Attribute.JUMP_STRENGTH, 0, 300);
            sound(b, Sound.BLOCK_ANVIL_LAND);
        });
    }

    private void add(String id, String name, String about, Consumer<Bots.Bot> run) {
        all.put(id, new BotTroll(id, name, about, run));
    }

    void troll(CommandSender by, Bots.Bot b, String id) {
        BotTroll t = id.equals("random") ? new ArrayList<>(all.values()).get(ThreadLocalRandom.current().nextInt(all.size())) : all.get(id);
        if (t == null) {
            Msg.error(by, "Bots can't get that troll. Bot trolls: " + String.join(", ", all.keySet()));
            return;
        }
        try {
            t.run().accept(b);
            Msg.ok(by, "Trolled the bot <white>" + b.name() + "</white> with <white>" + t.name() + "</white>.");
        } catch (Exception e) {
            Msg.error(by, "That troll didn't work on the bot: " + e.getMessage());
            plugin.getLogger().warning("Bot troll " + t.id() + " failed: " + e);
        }
    }

    /** Puts everything back on a bot right away. */
    void stop(Bots.Bot b) {
        List<BukkitTask> ts = tasks.remove(b);
        if (ts != null) for (BukkitTask t : ts) t.cancel();
        List<Runnable> us = undo.remove(b);
        if (us != null) for (Runnable u : us) try { u.run(); } catch (Exception ignored) { }
    }

    void stopAll() {
        for (Bots.Bot b : new ArrayList<>(undo.keySet())) stop(b);
        for (List<BukkitTask> ts : tasks.values()) for (BukkitTask t : ts) t.cancel();
        tasks.clear();
    }

    // ---------------------------------------------------------------- helpers

    static void smite(LivingEntity e) {
        if (e == null) return;
        e.getWorld().strikeLightningEffect(e.getLocation());
        e.damage(6);
        e.setFireTicks(60);
    }

    private void scale(Bots.Bot b, double to, long ticks) {
        for (Entity e : List.of(b.body(), b.looks())) {
            if (!(e instanceof LivingEntity le)) continue;
            AttributeInstance a = le.getAttribute(Attribute.SCALE);
            if (a == null) continue;
            double was = a.getBaseValue();
            a.setBaseValue(to);
            Runnable back = () -> { if (le.isValid()) a.setBaseValue(was == to ? 1 : was); };
            later(b, ticks, back);
            if (b.looks().equals(b.body())) break;
        }
        sound(b, to < 1 ? Sound.ENTITY_PLAYER_BURP : Sound.ENTITY_RAVAGER_ROAR);
    }

    private void attr(Bots.Bot b, Attribute at, double v, long ticks) {
        AttributeInstance a = b.body().getAttribute(at);
        if (a == null) return;
        double was = a.getBaseValue();
        a.setBaseValue(v);
        LivingEntity body = b.body();
        later(b, ticks, () -> { if (body.isValid()) a.setBaseValue(was); });
    }

    private static void effect(Bots.Bot b, PotionEffectType t, int seconds, int amp) {
        b.body().addPotionEffect(new PotionEffect(t, seconds * 20, amp, false, true));
    }

    private static void sound(Bots.Bot b, Sound s) {
        LivingEntity e = b.body();
        if (e != null) e.getWorld().playSound(e.getLocation(), s, 1f, 1f);
    }

    private static void particles(Bots.Bot b, Particle p, int n) {
        LivingEntity e = b.body();
        if (e != null) e.getWorld().spawnParticle(p, e.getLocation().add(0, 1, 0), n, 0.4, 0.6, 0.4, 0.02);
    }

    /** Runs undo after a while (or right away on /trolls stop). */
    private void later(Bots.Bot b, long ticks, Runnable back) {
        Runnable[] once = new Runnable[1];
        boolean[] done = {false};
        once[0] = () -> { if (!done[0]) { done[0] = true; back.run(); } };
        undo.computeIfAbsent(b, k -> new ArrayList<>()).add(once[0]);
        tasks.computeIfAbsent(b, k -> new ArrayList<>()).add(Bukkit.getScheduler().runTaskLater(plugin, () -> {
            once[0].run();
            List<Runnable> us = undo.get(b);
            if (us != null) { us.remove(once[0]); if (us.isEmpty()) undo.remove(b); }
        }, ticks));
    }

    private void repeat(Bots.Bot b, long every, int times, java.util.function.IntConsumer run) {
        int[] n = {0};
        BukkitTask[] t = new BukkitTask[1];
        t[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (n[0]++ >= times || b.body() == null) { t[0].cancel(); return; }
            run.accept(n[0]);
        }, 0L, every);
        tasks.computeIfAbsent(b, k -> new ArrayList<>()).add(t[0]);
    }

    /** /smite: a real lightning bolt on a player, a bot, or where you look. */
    void smiteCommand(CommandSender s, String[] a) {
        if (a.length == 0) {
            if (!(s instanceof Player p)) { Msg.error(s, "Usage: /smite <player|bot>"); return; }
            var hit = p.getTargetBlockExact(120);
            Location at = hit != null ? hit.getLocation().add(0.5, 1, 0.5) : p.getEyeLocation().add(p.getLocation().getDirection().multiply(30));
            at.getWorld().strikeLightning(at);
            Msg.ok(s, "Smite!");
            return;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t != null) {
            if (!plugin.mayTroll(s, t)) { Msg.error(s, t.getName() + " is a higher (or the same) rank, or has troll protection on."); return; }
            t.getWorld().strikeLightning(t.getLocation());
            Msg.ok(s, "Smote <white>" + t.getName() + "</white>.");
            return;
        }
        Bots.Bot b = Bots.find(s, a[0]);
        if (b == null) { Msg.error(s, a[0] + " isn't online, and there's no bot with that name."); return; }
        smite(b.body());
        Msg.ok(s, "Smote the bot <white>" + b.name() + "</white>.");
    }
}
