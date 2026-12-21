package me.minusorgans;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

final class Effects implements Listener {
    private static final Set<String> BAD = Set.of("slowness", "mining_fatigue", "nausea", "blindness", "hunger",
            "weakness", "poison", "wither", "levitation", "unluck", "darkness", "bad_omen", "infested",
            "oozing", "weaving", "wind_charged");

    private final MinusOrgans plugin;
    private final NamespacedKey stump, mod;
    private final Map<UUID, Set<Location>> ceilings = new HashMap<>();
    private final Map<UUID, Vector> moves = new HashMap<>();
    private final Map<UUID, Integer> movedAt = new HashMap<>(), chews = new HashMap<>();
    private final Set<UUID> crawling = new HashSet<>(), blind = new HashSet<>();

    Effects(MinusOrgans plugin) {
        this.plugin = plugin;
        stump = new NamespacedKey(plugin, "stump");
        mod = new NamespacedKey(plugin, "modifier");
    }

    private boolean has(Player p, Part part) { return plugin.lost(p, part); }
    private boolean noLegs(Player p) { return has(p, Part.LEFT_LEG) && has(p, Part.RIGHT_LEG); }
    private static boolean roll(int oneIn) { return ThreadLocalRandom.current().nextInt(oneIn) == 0; }

    // ---------- every tick ----------
    void tick(Player p) {
        int now = Bukkit.getCurrentTick();
        boolean moving = now - movedAt.getOrDefault(p.getUniqueId(), -100) < 5;
        PlayerInventory inv = p.getInventory();

        if (has(p, Part.RIGHT_ARM)) removeHotbar(p);
        if (has(p, Part.LEFT_ARM) && !isStump(inv.getItemInOffHand())) {
            ItemStack old = inv.getItemInOffHand();
            inv.setItemInOffHand(stumpItem());
            giveBack(p, old);
        }

        int legs = (has(p, Part.LEFT_LEG) ? 1 : 0) + (has(p, Part.RIGHT_LEG) ? 1 : 0);
        attribute(p, Attribute.MOVEMENT_SPEED, legs > 0, -0.3 * legs);
        attribute(p, Attribute.JUMP_STRENGTH, legs == 2, -1);
        attribute(p, Attribute.BLOCK_BREAK_SPEED, has(p, Part.RIGHT_ARM), -1);

        if (legs == 2) crawl(p, moving);
        else release(p);

        breathe(p, moving);

        if (has(p, Part.SPINE)) {
            String[] v = p.getPersistentDataContainer()
                    .getOrDefault(plugin.lockKey, PersistentDataType.STRING, "0,0").split(",");
            float yaw = Float.parseFloat(v[0]), pitch = Float.parseFloat(v[1]);
            Location at = p.getLocation();
            if (Math.abs(at.getYaw() - yaw) > 0.5 || Math.abs(at.getPitch() - pitch) > 0.5) p.setRotation(yaw, pitch);
        }

        if (now % 20 == 0) {
            eyes(p);
            if (has(p, Part.TOES) && moving && p.isOnGround() && roll(12)) trip(p);
            if (has(p, Part.FINGERS) && roll(20)) fumble(p);
            if (has(p, Part.BRAIN)) brain(p);
        }
    }

    private void attribute(Player p, Attribute type, boolean on, double amount) {
        AttributeInstance a = p.getAttribute(type);
        if (a == null) return;
        AttributeModifier current = a.getModifier(mod);
        if (current != null && on && current.getAmount() == amount) return;
        if (current != null) a.removeModifier(mod);
        if (on) a.addTransientModifier(new AttributeModifier(mod, amount, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    // Fake barrier blocks (only this player sees them) force the client to crawl
    private void crawl(Player p, boolean moving) {
        if (p.isInsideVehicle() || p.isFlying()) { release(p); return; }
        crawling.add(p.getUniqueId());
        p.setPose(Pose.SWIMMING, true);
        Set<Location> next = new HashSet<>();
        if (p.isInWater()) {
            Vector m = moving ? moves.getOrDefault(p.getUniqueId(), new Vector()) : new Vector();
            p.setVelocity(new Vector(m.getX() * 0.5, -0.15, m.getZ() * 0.5));
        } else {
            Location at = p.getLocation();
            int y = (int) Math.floor(at.getY() + 1.5);
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) {
                    Block b = at.getWorld().getBlockAt(at.getBlockX() + x, y, at.getBlockZ() + z);
                    if (b.isPassable() && !b.isLiquid()) next.add(b.getLocation());
                }
        }
        Set<Location> old = ceilings.getOrDefault(p.getUniqueId(), Set.of());
        for (Location l : old)
            if (!next.contains(l) && l.getWorld() == p.getWorld()) p.sendBlockChange(l, l.getBlock().getBlockData());
        for (Location l : next)
            if (!old.contains(l) || Bukkit.getCurrentTick() % 10 == 0) p.sendBlockChange(l, Material.BARRIER.createBlockData());
        ceilings.put(p.getUniqueId(), next);
    }

    void release(Player p) {
        Set<Location> old = ceilings.remove(p.getUniqueId());
        if (old != null)
            for (Location l : old)
                if (l.getWorld() == p.getWorld()) p.sendBlockChange(l, l.getBlock().getBlockData());
        if (crawling.remove(p.getUniqueId())) p.setPose(Pose.STANDING, false);
    }

    private boolean exerting(Player p, boolean moving) {
        int lungs = (has(p, Part.LEFT_LUNG) ? 1 : 0) + (has(p, Part.RIGHT_LUNG) ? 1 : 0);
        return lungs > 0 && moving && (p.isSprinting() || lungs == 2);
    }

    private void breathe(Player p, boolean moving) {
        if (!exerting(p, moving)) return;
        int air = Math.max(-20, p.getRemainingAir() - (p.isSprinting() ? 3 : 1));
        if (air <= -20) {
            air = 0;
            p.damage(2, DamageSource.builder(DamageType.DROWN).build());
        }
        p.setRemainingAir(air);
    }

    @EventHandler
    public void air(EntityAirChangeEvent e) {
        if (e.getEntity() instanceof Player p && e.getAmount() > p.getRemainingAir()
                && exerting(p, Bukkit.getCurrentTick() - movedAt.getOrDefault(p.getUniqueId(), -100) < 5))
            e.setCancelled(true);
    }

    // Black title glyph covering half the screen (needs the resource pack)
    private void eyes(Player p) {
        boolean l = has(p, Part.LEFT_EYE), r = has(p, Part.RIGHT_EYE);
        if (!l && !r) return;
        String glyphs = (l ? "\uE002\uE001" : "") + (r ? "\uE001\uE002" : "");
        Component c = Component.text(glyphs, NamedTextColor.WHITE)
                .font(Key.key("minusorgans", "eyes")).shadowColor(ShadowColor.none());
        blind.add(p.getUniqueId());
        p.showTitle(Title.title(c, Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofSeconds(3), Duration.ZERO)));
    }

    private void trip(Player p) {
        p.setVelocity(p.getLocation().getDirection().setY(0).normalize().multiply(0.45).setY(0.2));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 4));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_SMALL_FALL, 1f, 1f);
        p.sendActionBar(Component.text("You tripped!"));
    }

    private void fumble(Player p) {
        PlayerInventory inv = p.getInventory();
        boolean off = roll(2);
        ItemStack item = off ? inv.getItemInOffHand() : inv.getItemInMainHand();
        if (item.isEmpty() || isStump(item)) return;
        p.getWorld().dropItemNaturally(p.getLocation(), item.clone()).setPickupDelay(40);
        if (off) inv.setItemInOffHand(null); else inv.setItemInMainHand(null);
        p.sendActionBar(Component.text("It slipped out of your hand!"));
    }

    private void brain(Player p) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, PotionEffect.INFINITE_DURATION, 0, false, false));
        if (roll(8)) p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, false));
        if (roll(8)) p.getInventory().setHeldItemSlot(ThreadLocalRandom.current().nextInt(9));
        if (roll(10)) {
            var r = ThreadLocalRandom.current();
            p.setVelocity(new Vector(r.nextDouble(-0.4, 0.4), 0.1, r.nextDouble(-0.4, 0.4)));
        }
        if (roll(10) && !has(p, Part.SPINE))
            p.setRotation(p.getLocation().getYaw() + ThreadLocalRandom.current().nextInt(-90, 91), p.getLocation().getPitch());
    }

    // ---------- missing arms ----------
    private ItemStack stumpItem() {
        ItemStack i = new ItemStack(Material.GRAY_DYE);
        i.editMeta(m -> {
            m.displayName(Component.text("Missing arm", NamedTextColor.RED));
            m.getPersistentDataContainer().set(stump, PersistentDataType.BOOLEAN, true);
        });
        return i;
    }

    private boolean isStump(ItemStack i) {
        return i != null && !i.isEmpty() && i.getPersistentDataContainer().has(stump);
    }

    private void giveBack(Player p, ItemStack item) {
        if (item == null || item.isEmpty() || isStump(item)) return;
        p.getInventory().addItem(item).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
    }

    private void removeHotbar(Player p) {
        List<ItemStack> taken = new ArrayList<>();
        for (int s = 0; s < 9; s++) {
            ItemStack i = p.getInventory().getItem(s);
            if (isStump(i)) continue;
            if (i != null) taken.add(i);
            p.getInventory().setItem(s, stumpItem());
        }
        taken.forEach(i -> giveBack(p, i));
    }

    void restore(Player p) {
        release(p);
        for (int s = 0; s < p.getInventory().getSize(); s++)
            if (isStump(p.getInventory().getItem(s))) p.getInventory().setItem(s, null);
        for (Attribute a : List.of(Attribute.MOVEMENT_SPEED, Attribute.JUMP_STRENGTH, Attribute.BLOCK_BREAK_SPEED))
            attribute(p, a, false, 0);
        if (has(p, Part.BRAIN)) p.removePotionEffect(PotionEffectType.NAUSEA);
        if (blind.remove(p.getUniqueId())) p.clearTitle();
    }

    @EventHandler
    public void click(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack hot = e.getHotbarButton() >= 0 ? p.getInventory().getItem(e.getHotbarButton()) : null;
        boolean offSwap = e.getClick() == ClickType.SWAP_OFFHAND && isStump(p.getInventory().getItemInOffHand());
        if (isStump(e.getCurrentItem()) || isStump(e.getCursor()) || isStump(hot) || offSwap) e.setCancelled(true);
    }

    @EventHandler public void drop(PlayerDropItemEvent e) { if (isStump(e.getItemDrop().getItemStack())) e.setCancelled(true); }
    @EventHandler public void swap(PlayerSwapHandItemsEvent e) { if (isStump(e.getMainHandItem()) || isStump(e.getOffHandItem())) e.setCancelled(true); }
    @EventHandler public void death(PlayerDeathEvent e) { e.getDrops().removeIf(this::isStump); }
    @EventHandler public void use(PlayerInteractEntityEvent e) { if (isStump(e.getPlayer().getInventory().getItem(e.getHand()))) e.setCancelled(true); }
    @EventHandler public void attack(PrePlayerAttackEntityEvent e) {
        // no right arm = no main-hand attacks
        if (has(e.getPlayer(), Part.RIGHT_ARM) && plugin.active(e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler public void breaking(BlockBreakEvent e) {
        if (has(e.getPlayer(), Part.RIGHT_ARM) && plugin.active(e.getPlayer())) e.setCancelled(true);
    }

    // ---------- movement ----------
    @EventHandler
    public void move(PlayerMoveEvent e) {
        Vector d = e.getTo().toVector().subtract(e.getFrom().toVector()).setY(0);
        if (d.lengthSquared() < 0.001) return;
        moves.put(e.getPlayer().getUniqueId(), d);
        movedAt.put(e.getPlayer().getUniqueId(), Bukkit.getCurrentTick());
    }

    // ---------- organs ----------
    @EventHandler(ignoreCancelled = true)
    public void regen(EntityRegainHealthEvent e) {
        var why = e.getRegainReason();
        if (e.getEntity() instanceof Player p && has(p, Part.HEART)
                && (why == EntityRegainHealthEvent.RegainReason.SATIATED || why == EntityRegainHealthEvent.RegainReason.REGEN))
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void potion(EntityPotionEffectEvent e) {
        PotionEffect fx = e.getNewEffect();
        if (!(e.getEntity() instanceof Player p) || fx == null || !has(p, Part.LIVER)) return;
        if (e.getCause() == EntityPotionEffectEvent.Cause.PLUGIN || fx.isInfinite()) return;
        if (!BAD.contains(fx.getType().getKey().getKey())) return;
        Bukkit.getScheduler().runTask(plugin, () -> p.addPotionEffect(fx.withDuration(fx.getDuration() * 2)));
    }

    @EventHandler(ignoreCancelled = true)
    public void eat(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        if (!e.getItem().getType().isEdible()) return; // potions and milk still work
        if (has(p, Part.STOMACH)) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("You have no stomach."));
        } else if (has(p, Part.TEETH) && chews.merge(p.getUniqueId(), 1, Integer::sum) < 3) {
            e.setCancelled(true);
            p.sendActionBar(Component.text("Keep chewing..."));
        } else {
            chews.remove(p.getUniqueId());
        }
    }

    @EventHandler
    public void cake(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b != null && b.getType().name().endsWith("CAKE")
                && has(e.getPlayer(), Part.STOMACH)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void food(FoodLevelChangeEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getItem() == null || !has(p, Part.INTESTINES)) return;
        int gain = e.getFoodLevel() - p.getFoodLevel();
        if (gain <= 0) return;
        e.setFoodLevel(p.getFoodLevel() + Math.max(1, gain / 2));
        float before = p.getSaturation();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.getSaturation() > before) p.setSaturation(before + (p.getSaturation() - before) / 2);
        });
    }

    // ---------- join / quit ----------
    @EventHandler public void join(PlayerJoinEvent e) { plugin.hearing().attach(e.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent e) {
        release(e.getPlayer());
        plugin.hearing().detach(e.getPlayer());
    }
}
