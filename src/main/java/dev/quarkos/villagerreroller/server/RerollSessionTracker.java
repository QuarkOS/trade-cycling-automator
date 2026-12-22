package dev.quarkos.villagerreroller.server;

import dev.quarkos.villagerreroller.net.RerollCodec;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Per-player reroll and denial-log tracking used by {@link RerollHost}.
 * Pure Java so unit tests run identically across every supported Minecraft version and loader.
 */
final class RerollSessionTracker {
    static final long DENY_COOLDOWN_TICKS = 10L;

    private final Map<UUID, Long> lastAccepted = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastLoggedDeny = new ConcurrentHashMap<>();

    void clear() {
        lastAccepted.clear();
        lastLoggedDeny.clear();
    }

    void remove(UUID id) {
        if (id == null) {
            return;
        }
        lastAccepted.remove(id);
        lastLoggedDeny.remove(id);
    }

    long lastAccepted(UUID id) {
        return id == null ? -1L : lastAccepted.getOrDefault(id, -1L);
    }

    void recordAccepted(UUID id, long now) {
        if (id != null) {
            lastAccepted.put(id, now);
        }
    }

    boolean hasAccepted(UUID id) {
        return id != null && lastAccepted.containsKey(id);
    }

    boolean hasLoggedDeny(UUID id) {
        return id != null && lastLoggedDeny.containsKey(id);
    }

    boolean shouldLogDenial(UUID id, long now) {
        if (id == null) {
            return true;
        }
        boolean[] allowed = new boolean[1];
        lastLoggedDeny.compute(id, (key, last) -> {
            if (last != null && now >= last && now - last < DENY_COOLDOWN_TICKS) {
                return last;
            }
            allowed[0] = true;
            return now;
        });
        return allowed[0];
    }

    /**
     * Always sends the {@link RerollCodec.Result} packet to the client, and emits a debug log
     * at most once per {@link #DENY_COOLDOWN_TICKS} for non-OK, non-COOLDOWN denials.
     */
    void reply(UUID playerId, String playerName, long now, int nonce, RerollCodec.Deny deny,
               Consumer<byte[]> sender, Consumer<String> debugLog) {
        sender.accept(RerollCodec.result(new RerollCodec.Result(nonce, deny)));
        if (deny != RerollCodec.Deny.OK && deny != RerollCodec.Deny.COOLDOWN && shouldLogDenial(playerId, now)) {
            debugLog.accept("villager_reroller denied " + deny + " for " + playerName + ": " + RerollCodec.CHANNEL);
        }
    }
}
