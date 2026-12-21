package dev.quarkos.villagerreroller.server;

import com.mojang.authlib.GameProfile;
import dev.quarkos.villagerreroller.net.RerollCodec;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RerollHostTest {
    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @TempDir
    Path temp;

    @Test
    void deniedRequestBurstsNeverEmitInfoLogsAndAreThrottledPerPlayer() throws Exception {
        StubLevel level = allocate(StubLevel.class);
        level.stubServer = allocate(DedicatedServer.class);
        level.stubGameTime = 100L;

        StubPlayer player = allocate(StubPlayer.class);
        player.stubLevel = level;
        player.stubUuid = UUID.randomUUID();
        player.stubProfile = new GameProfile(player.stubUuid, "Spammer");
        //? if <1.20 {
        /*player.level = level;
        *///?}

        List<byte[]> sent = new ArrayList<>();
        RerollHost.Transport transport = new RerollHost.Transport() {
            @Override
            public void send(ServerPlayer target, byte[] packet) {
                sent.add(packet);
            }

            @Override
            public boolean canSend(ServerPlayer target) {
                return true;
            }
        };

        byte[] requestPacket = RerollCodec.request(new RerollCodec.Request(0, 0));
        assertEquals(4, requestPacket.length);

        CapturingAppender appender = new CapturingAppender();
        Logger logger = (Logger) LogManager.getLogger("villager_reroller");
        Level previousLevel = logger.getLevel();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try {
            // 1. Default config -> NOT_VILLAGER
            RerollHost.bind(transport, ServerSettings.defaults());
            appender.events.clear();
            sent.clear();
            for (int i = 0; i < 100; i++) {
                RerollHost.handle(player, requestPacket);
            }
            assertDenialBurst(appender, sent, RerollCodec.Deny.NOT_VILLAGER);

            // 2. enabled: false -> DISABLED
            Path disabledFile = temp.resolve("disabled.json");
            Files.writeString(disabledFile, "{\"enabled\": false}");
            RerollHost.bind(transport, ServerSettings.load(disabledFile));
            appender.events.clear();
            sent.clear();
            for (int i = 0; i < 100; i++) {
                RerollHost.handle(player, requestPacket);
            }
            assertDenialBurst(appender, sent, RerollCodec.Deny.DISABLED);

            // 3. requirePermission: true -> PERMISSION
            Path permFile = temp.resolve("perm.json");
            Files.writeString(permFile, "{\"requirePermission\": true}");
            RerollHost.bind(transport, ServerSettings.load(permFile));
            appender.events.clear();
            sent.clear();
            for (int i = 0; i < 100; i++) {
                RerollHost.handle(player, requestPacket);
            }
            assertDenialBurst(appender, sent, RerollCodec.Deny.PERMISSION);

            // Advancing past the denial cooldown window allows one new denial reply + debug log.
            level.stubGameTime += RerollHost.DENY_COOLDOWN_TICKS;
            appender.events.clear();
            sent.clear();
            RerollHost.handle(player, requestPacket);
            assertDenialBurst(appender, sent, RerollCodec.Deny.PERMISSION);
        } finally {
            logger.removeAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }
    }

    @Test
    void disconnectRemovesPlayerFromTrackingMaps() throws Exception {
        StubLevel level = allocate(StubLevel.class);
        level.stubServer = allocate(DedicatedServer.class);
        level.stubGameTime = 200L;

        StubPlayer player = allocate(StubPlayer.class);
        player.stubLevel = level;
        player.stubUuid = UUID.randomUUID();
        player.stubProfile = new GameProfile(player.stubUuid, "Leaver");
        //? if <1.20 {
        /*player.level = level;
        *///?}

        List<byte[]> sent = new ArrayList<>();
        RerollHost.bind(new RerollHost.Transport() {
            @Override
            public void send(ServerPlayer target, byte[] packet) {
                sent.add(packet);
            }

            @Override
            public boolean canSend(ServerPlayer target) {
                return true;
            }
        }, ServerSettings.defaults());

        byte[] requestPacket = RerollCodec.request(new RerollCodec.Request(0, 1));
        RerollHost.handle(player, requestPacket);
        assertEquals(1, sent.size());

        Map<UUID, Long> lastMap = staticMap("LAST");
        Map<UUID, Long> lastDenyMap = staticMap("LAST_DENY");
        lastMap.put(player.stubUuid, 200L);
        assertTrue(lastMap.containsKey(player.stubUuid));
        assertTrue(lastDenyMap.containsKey(player.stubUuid));

        RerollHost.onDisconnect(player);
        assertFalse(lastMap.containsKey(player.stubUuid));
        assertFalse(lastDenyMap.containsKey(player.stubUuid));

        // After disconnect and reconnect, a new denial is not blocked by stale state.
        RerollHost.handle(player, requestPacket);
        assertEquals(2, sent.size());
    }

    private static void assertDenialBurst(CapturingAppender appender, List<byte[]> sent, RerollCodec.Deny expected) {
        long infoDenials = appender.events.stream()
                .filter(e -> e.level == Level.INFO && e.message.contains("villager_reroller denied"))
                .count();
        long debugDenials = appender.events.stream()
                .filter(e -> e.level == Level.DEBUG && e.message.contains("villager_reroller denied " + expected))
                .count();
        assertEquals(0L, infoDenials, "Denied requests must not emit INFO logs");
        assertEquals(1L, debugDenials, "Burst of 100 denials in one tick should emit exactly 1 DEBUG log");
        assertEquals(1, sent.size(), "First denial must reach client; repeated denials in window must be throttled");
        Object decoded = RerollCodec.decode(sent.get(0));
        RerollCodec.Result result = assertInstanceOf(RerollCodec.Result.class, decoded);
        assertEquals(expected, result.deny());
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, Long> staticMap(String fieldName) throws Exception {
        Field field = RerollHost.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return (Map<UUID, Long>) field.get(null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Unsafe unsafe = (Unsafe) field.get(null);
        return (T) unsafe.allocateInstance(type);
    }

    private record CapturedEvent(Level level, String message) {
    }

    private static final class CapturingAppender extends AbstractAppender {
        final List<CapturedEvent> events = new ArrayList<>();

        CapturingAppender() {
            super("RerollHostTestCapture", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            events.add(new CapturedEvent(event.getLevel(), event.getMessage().getFormattedMessage()));
        }
    }

    private static final class StubLevel extends ServerLevel {
        MinecraftServer stubServer;
        long stubGameTime;

        private StubLevel() {
            super(null, null, null, null, null, null, false, 0L, null, false, null);
        }

        @Override
        public MinecraftServer getServer() {
            return stubServer;
        }

        @Override
        public long getGameTime() {
            return stubGameTime;
        }

        @Override
        public Entity getEntity(int id) {
            return null;
        }
    }

    private static final class StubPlayer extends ServerPlayer {
        ServerLevel stubLevel;
        UUID stubUuid;
        GameProfile stubProfile;

        private StubPlayer() {
            super(null, null, null, null);
        }

        //? if >=1.20 {
        @Override
        public ServerLevel level() {
            return stubLevel;
        }
        //?}

        @Override
        public UUID getUUID() {
            return stubUuid;
        }

        @Override
        public GameProfile getGameProfile() {
            return stubProfile;
        }

        //? if >=1.21.11 {
        @Override
        public net.minecraft.server.permissions.PermissionSet permissions() {
            return net.minecraft.server.permissions.PermissionSet.NO_PERMISSIONS;
        }
        //?} else {
        /*@Override
        public boolean hasPermissions(int level) {
            return false;
        }
        *///?}
    }
}
