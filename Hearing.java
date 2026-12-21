package me.minusorgans;

import io.netty.channel.*;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.bukkit.Location;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Filters the sound packets the server sends, based on which side they come from. */
final class Hearing {
    private static final String NAME = "minusorgans_ears";
    private final MinusOrgans plugin;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();

    private record State(boolean left, boolean right, double x, double z, float yaw, Map<Integer, double[]> entities) {
        boolean muted(double sx, double sz) {
            if (left && right) return true;
            double r = Math.toRadians(yaw);
            // positive = to the player's right
            double side = (sx - x) * -Math.cos(r) + (sz - z) * -Math.sin(r);
            return (left && side < -0.5) || (right && side > 0.5);
        }
    }

    Hearing(MinusOrgans plugin) { this.plugin = plugin; }

    private Channel channel(Player p) {
        return ((CraftPlayer) p).getHandle().connection.connection.channel;
    }

    void update(Player p) {
        boolean l = plugin.lost(p, Part.LEFT_EAR), r = plugin.lost(p, Part.RIGHT_EAR);
        if (!l && !r) { states.remove(p.getUniqueId()); return; }
        Map<Integer, double[]> near = new HashMap<>();
        for (Entity e : p.getNearbyEntities(32, 32, 32)) {
            Location at = e.getLocation();
            near.put(e.getEntityId(), new double[]{at.getX(), at.getZ()});
        }
        Location o = p.getLocation();
        states.put(p.getUniqueId(), new State(l, r, o.getX(), o.getZ(), o.getYaw(), near));
        if (l && r) p.stopAllSounds();
    }

    void attach(Player p) {
        UUID id = p.getUniqueId();
        Channel ch = channel(p);
        ch.eventLoop().submit(() -> {
            if (ch.pipeline().get(NAME) != null) ch.pipeline().remove(NAME);
            ch.pipeline().addBefore("packet_handler", NAME, new ChannelDuplexHandler() {
                @Override
                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
                    State s = states.get(id);
                    if (s != null) {
                        if (msg instanceof ClientboundSoundPacket snd && s.muted(snd.getX(), snd.getZ())) {
                            promise.setSuccess();
                            return;
                        }
                        if (msg instanceof ClientboundSoundEntityPacket snd) {
                            double[] at = s.entities().get(snd.getId());
                            if ((s.left() && s.right()) || (at != null && s.muted(at[0], at[1]))) {
                                promise.setSuccess();
                                return;
                            }
                        }
                    }
                    super.write(ctx, msg, promise);
                }
            });
        });
    }

    void detach(Player p) {
        states.remove(p.getUniqueId());
        Channel ch = channel(p);
        ch.eventLoop().submit(() -> {
            if (ch.pipeline().get(NAME) != null) ch.pipeline().remove(NAME);
        });
    }
}
