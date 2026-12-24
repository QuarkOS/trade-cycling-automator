package dev.quarkos.villagerreroller.net;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerRerollClientTest {
    private Logger logger;
    private Level previousLevel;
    private CapturingAppender appender;

    @BeforeEach
    void attachLogCapture() {
        logger = (Logger) LogManager.getLogger("villager_reroller");
        previousLevel = logger.getLevel();
        appender = new CapturingAppender();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void detachLogCapture() {
        ServerRerollClient.onDisconnect();
        if (logger != null) {
            if (appender != null) {
                logger.removeAppender(appender);
                appender.stop();
            }
            logger.setLevel(previousLevel);
        }
    }

    @Test
    void logsHelloCapabilityAtInfoOnlyOncePerConnection() {
        byte[] helloBytes = RerollCodec.hello(new RerollCodec.Hello(0, 0, 1, true, 8000));

        ServerRerollClient.onJoin();
        for (int i = 0; i < 50; i++) {
            ServerRerollClient.accept(helloBytes);
        }

        assertTrue(ServerRerollClient.available());
        assertEquals(1, appender.count(Level.INFO));
        assertEquals(49, appender.count(Level.DEBUG));
    }

    @Test
    void updatesCooldownTicksOnRepeatedHelloWithoutAdditionalInfoLogs() {
        ServerRerollClient.onJoin();
        ServerRerollClient.accept(RerollCodec.hello(new RerollCodec.Hello(0, 0, 5, true, 8000)));
        assertEquals(5, ServerRerollClient.cooldownTicks());
        assertEquals(1, appender.count(Level.INFO));

        ServerRerollClient.accept(RerollCodec.hello(new RerollCodec.Hello(1, 3, 12, false, 6000)));
        assertEquals(12, ServerRerollClient.cooldownTicks());
        assertEquals(1, appender.count(Level.INFO));
        assertEquals(1, appender.count(Level.DEBUG));

        ServerRerollClient.accept(RerollCodec.hello(new RerollCodec.Hello(0, 0, 0, true, 8000)));
        assertEquals(1, ServerRerollClient.cooldownTicks());
        assertEquals(1, appender.count(Level.INFO));
        assertEquals(2, appender.count(Level.DEBUG));
    }

    @Test
    void logsHelloAtInfoAgainAfterDisconnectAndReconnect() {
        byte[] helloBytes = RerollCodec.hello(new RerollCodec.Hello(0, 0, 1, true, 8000));

        ServerRerollClient.onJoin();
        for (int i = 0; i < 5; i++) {
            ServerRerollClient.accept(helloBytes);
        }
        assertTrue(ServerRerollClient.available());
        assertEquals(1, appender.count(Level.INFO));
        assertEquals(4, appender.count(Level.DEBUG));

        ServerRerollClient.onDisconnect();
        assertFalse(ServerRerollClient.available());

        ServerRerollClient.onJoin();
        for (int i = 0; i < 5; i++) {
            ServerRerollClient.accept(helloBytes);
        }
        assertTrue(ServerRerollClient.available());
        assertEquals(2, appender.count(Level.INFO));
        assertEquals(8, appender.count(Level.DEBUG));
    }

    private static final class CapturingAppender extends AbstractAppender {
        private final List<Level> levels = new ArrayList<>();

        private CapturingAppender() {
            super("ServerRerollClientTestAppender", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            levels.add(event.getLevel());
        }

        long count(Level level) {
            return levels.stream().filter(level::equals).count();
        }
    }
}
