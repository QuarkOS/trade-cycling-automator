package dev.quarkos.villagerreroller.server;

import dev.quarkos.villagerreroller.net.RerollCodec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RerollHostTest {
    @Test
    void deniedRequestBurstsThrottleDebugLogsWhileStillSendingAllClientReplies() {
        UUID playerId = UUID.randomUUID();
        long gameTime = 100L;
        RerollSessionTracker tracker = new RerollSessionTracker();
        List<byte[]> sent = new ArrayList<>();
        List<String> debugLogs = new ArrayList<>();

        for (RerollCodec.Deny deny : List.of(
                RerollCodec.Deny.NOT_VILLAGER,
                RerollCodec.Deny.DISABLED,
                RerollCodec.Deny.PERMISSION)) {
            tracker.clear();
            sent.clear();
            debugLogs.clear();
            for (int nonce = 0; nonce < 100; nonce++) {
                tracker.reply(playerId, "Spammer", gameTime, nonce, deny, sent::add, debugLogs::add);
            }
            assertEquals(1, debugLogs.size(), "Burst of 100 denials in one tick should emit exactly 1 debug log");
            assertTrue(debugLogs.get(0).contains("villager_reroller denied " + deny));
            assertEquals(100, sent.size(), "Every request must still receive its Result reply packet");
            for (int nonce = 0; nonce < 100; nonce++) {
                RerollCodec.Result result = assertInstanceOf(RerollCodec.Result.class, RerollCodec.decode(sent.get(nonce)));
                assertEquals(nonce, result.nonce());
                assertEquals(deny, result.deny());
            }
        }

        // Advancing past the denial cooldown window allows one new debug log while still sending the reply.
        gameTime += RerollSessionTracker.DENY_COOLDOWN_TICKS;
        sent.clear();
        debugLogs.clear();
        tracker.reply(playerId, "Spammer", gameTime, 100, RerollCodec.Deny.PERMISSION, sent::add, debugLogs::add);
        assertEquals(1, debugLogs.size());
        assertTrue(debugLogs.get(0).contains("villager_reroller denied PERMISSION"));
        assertEquals(1, sent.size());
        RerollCodec.Result result = assertInstanceOf(RerollCodec.Result.class, RerollCodec.decode(sent.get(0)));
        assertEquals(100, result.nonce());
        assertEquals(RerollCodec.Deny.PERMISSION, result.deny());
    }

    @Test
    void cooldownDenialsDoNotSuppressSubsequentDenialLogs() {
        UUID playerId = UUID.randomUUID();
        RerollSessionTracker tracker = new RerollSessionTracker();
        List<byte[]> sent = new ArrayList<>();
        List<String> debugLogs = new ArrayList<>();

        tracker.reply(playerId, "Player", 100L, 1, RerollCodec.Deny.COOLDOWN, sent::add, debugLogs::add);
        assertEquals(1, sent.size());
        assertEquals(0, debugLogs.size());
        assertFalse(tracker.hasLoggedDeny(playerId));

        // A different denial within DENY_COOLDOWN_TICKS must still emit its debug log.
        tracker.reply(playerId, "Player", 100L, 2, RerollCodec.Deny.COST, sent::add, debugLogs::add);
        assertEquals(2, sent.size());
        assertEquals(1, debugLogs.size());
        assertTrue(debugLogs.get(0).contains("villager_reroller denied COST"));
        assertTrue(tracker.hasLoggedDeny(playerId));

        RerollCodec.Result first = assertInstanceOf(RerollCodec.Result.class, RerollCodec.decode(sent.get(0)));
        RerollCodec.Result second = assertInstanceOf(RerollCodec.Result.class, RerollCodec.decode(sent.get(1)));
        assertEquals(1, first.nonce());
        assertEquals(RerollCodec.Deny.COOLDOWN, first.deny());
        assertEquals(2, second.nonce());
        assertEquals(RerollCodec.Deny.COST, second.deny());
    }

    @Test
    void okRepliesNeverTouchDenialThrottle() {
        UUID playerId = UUID.randomUUID();
        RerollSessionTracker tracker = new RerollSessionTracker();
        List<byte[]> sent = new ArrayList<>();
        List<String> debugLogs = new ArrayList<>();

        tracker.reply(playerId, "Player", 100L, 7, RerollCodec.Deny.OK, sent::add, debugLogs::add);
        assertEquals(1, sent.size());
        assertEquals(0, debugLogs.size());
        assertFalse(tracker.hasLoggedDeny(playerId));

        RerollCodec.Result result = assertInstanceOf(RerollCodec.Result.class, RerollCodec.decode(sent.get(0)));
        assertEquals(7, result.nonce());
        assertEquals(RerollCodec.Deny.OK, result.deny());
    }

    @Test
    void disconnectRemovesPlayerFromTrackingMaps() {
        UUID playerId = UUID.randomUUID();
        RerollSessionTracker tracker = new RerollSessionTracker();
        List<byte[]> sent = new ArrayList<>();
        List<String> debugLogs = new ArrayList<>();

        tracker.recordAccepted(playerId, 200L);
        tracker.reply(playerId, "Leaver", 200L, 1, RerollCodec.Deny.NOT_VILLAGER, sent::add, debugLogs::add);
        assertEquals(1, sent.size());
        assertEquals(1, debugLogs.size());
        assertTrue(tracker.hasAccepted(playerId));
        assertTrue(tracker.hasLoggedDeny(playerId));

        tracker.remove(playerId);
        assertFalse(tracker.hasAccepted(playerId));
        assertFalse(tracker.hasLoggedDeny(playerId));
        assertEquals(-1L, tracker.lastAccepted(playerId));

        // After disconnect and reconnect, a new denial log is not throttled by stale state.
        assertTrue(tracker.shouldLogDenial(playerId, 200L));
    }

    @Test
    void shouldLogDenialIsAtomicUnderConcurrentBurst() throws Exception {
        UUID playerId = UUID.randomUUID();
        RerollSessionTracker tracker = new RerollSessionTracker();

        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    if (tracker.shouldLogDenial(playerId, 500L)) {
                        allowed.incrementAndGet();
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }
            assertEquals(1, allowed.get(), "Exactly one concurrent denial in a tick should be allowed to log");
        } finally {
            pool.shutdownNow();
        }
    }
}
