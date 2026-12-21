package me.minusorgans;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class MinusOrgans extends JavaPlugin {
    private NamespacedKey partsKey, timerKey;
    NamespacedKey lockKey;
    private final Map<UUID, EnumSet<Part>> cache = new HashMap<>();
    private Effects effects;
    private Hearing hearing;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        partsKey = new NamespacedKey(this, "parts");
        timerKey = new NamespacedKey(this, "timer");
        lockKey = new NamespacedKey(this, "spine");
        hearing = new Hearing(this);
        effects = new Effects(this);
        getServer().getPluginManager().registerEvents(effects, this);
        Bukkit.getOnlinePlayers().forEach(hearing::attach);
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                hearing.update(p);
                if (active(p)) effects.tick(p);
                else effects.release(p);
            }
        }, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, this::countdown, 20L, 20L);
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            effects.release(p);
            hearing.detach(p);
        }
    }

    Hearing hearing() { return hearing; }

    boolean active(Player p) {
        return !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    EnumSet<Part> parts(Player p) {
        return cache.computeIfAbsent(p.getUniqueId(), id -> {
            EnumSet<Part> set = EnumSet.noneOf(Part.class);
            String s = p.getPersistentDataContainer().getOrDefault(partsKey, PersistentDataType.STRING, "");
            for (String n : s.split(",")) if (!n.isEmpty()) set.add(Part.valueOf(n));
            return set;
        });
    }

    boolean lost(Player p, Part part) { return parts(p).contains(part); }

    private boolean allowed(Player p, Part part) {
        if (lost(p, part)) return false;
        boolean noLegs = lost(p, Part.LEFT_LEG) && lost(p, Part.RIGHT_LEG);
        if (noLegs && (part == Part.TOES || part == Part.LEFT_ARM || part == Part.RIGHT_ARM)) return false;
        // no arms means there's nothing left for fingers to be on
        return !(part == Part.FINGERS && lost(p, Part.LEFT_ARM) && lost(p, Part.RIGHT_ARM));
    }

    void lose(Player p, Part part) {
        parts(p).add(part);
        p.getPersistentDataContainer().set(partsKey, PersistentDataType.STRING,
                String.join(",", parts(p).stream().map(Enum::name).toList()));
        if (part == Part.SPINE) {
            p.getPersistentDataContainer().set(lockKey, PersistentDataType.STRING,
                    p.getLocation().getYaw() + "," + p.getLocation().getPitch());
        }
        Bukkit.broadcast(Component.text(p.getName() + " lost their " + part.nice() + "!", NamedTextColor.RED));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_HURT, 1f, 0.6f);
    }

    private void countdown() {
        if (!getConfig().getBoolean("running")) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!active(p)) continue;
            var data = p.getPersistentDataContainer();
            int t = data.getOrDefault(timerKey, PersistentDataType.INTEGER, 0) + 1;
            if (t >= getConfig().getInt("interval-seconds", 60)) {
                t = 0;
                List<Part> options = Arrays.stream(Part.values()).filter(x -> allowed(p, x)).toList();
                if (!options.isEmpty())
                    lose(p, options.get(ThreadLocalRandom.current().nextInt(options.size())));
            }
            data.set(timerKey, PersistentDataType.INTEGER, t);
        }
    }

    private void reset(Player p) {
        effects.restore(p);
        var data = p.getPersistentDataContainer();
        data.remove(partsKey);
        data.remove(timerKey);
        data.remove(lockKey);
        cache.remove(p.getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 0) return false;
        switch (a[0].toLowerCase()) {
            case "start", "stop" -> {
                getConfig().set("running", a[0].equalsIgnoreCase("start"));
                saveConfig();
                s.sendMessage("Minus Organs " + (getConfig().getBoolean("running") ? "started." : "stopped."));
            }
            case "list" -> {
                for (Player p : Bukkit.getOnlinePlayers()) s.sendMessage(p.getName() + " has lost: " + parts(p));
            }
            case "reset" -> {
                Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player me ? me : null);
                if (p == null) { s.sendMessage("Player not found."); return true; }
                reset(p);
                s.sendMessage("Restored " + p.getName() + ".");
            }
            case "give" -> {
                if (a.length < 3) return false;
                Player p = Bukkit.getPlayerExact(a[1]);
                try {
                    Part part = Part.valueOf(a[2].toUpperCase());
                    if (p != null && !lost(p, part)) lose(p, part);
                    else s.sendMessage("Player not found or already lost it.");
                } catch (IllegalArgumentException e) {
                    s.sendMessage("Parts: " + Arrays.toString(Part.values()));
                }
            }
            default -> { return false; }
        }
        return true;
    }
}
