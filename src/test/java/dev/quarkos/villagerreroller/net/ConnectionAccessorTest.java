package dev.quarkos.villagerreroller.net;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class ConnectionAccessorTest {
    private static class FakeConnection {
    }

    private static final class SubConnection extends FakeConnection {
    }

    private static final class MethodListener119 {
        private final FakeConnection value;

        private MethodListener119(FakeConnection value) {
            this.value = value;
        }

        public FakeConnection getConnection() {
            return value;
        }
    }

    private static final class SubtypeMethodListener {
        private final SubConnection value;

        private SubtypeMethodListener(SubConnection value) {
            this.value = value;
        }

        private SubConnection getConnection() {
            return value;
        }
    }

    private static final class PrivateFieldListener1201 {
        private final FakeConnection connection;

        private PrivateFieldListener1201(FakeConnection connection) {
            this.connection = connection;
        }
    }

    private static class CommonPacketListenerBase {
        protected final FakeConnection connection;

        private CommonPacketListenerBase(FakeConnection connection) {
            this.connection = connection;
        }
    }

    private static class GamePacketListener1202 extends CommonPacketListenerBase {
        private GamePacketListener1202(FakeConnection connection) {
            super(connection);
        }
    }

    private static final class CustomProxyListener extends GamePacketListener1202 {
        private CustomProxyListener(FakeConnection connection) {
            super(connection);
        }
    }

    private static final class MethodBeatsFieldListener {
        private final FakeConnection connection;
        private final FakeConnection fromMethod;

        private MethodBeatsFieldListener(FakeConnection connection, FakeConnection fromMethod) {
            this.connection = connection;
            this.fromMethod = fromMethod;
        }

        private FakeConnection getConnection() {
            return fromMethod;
        }
    }

    private static final class MismatchedTypesWithParent extends CommonPacketListenerBase {
        @SuppressWarnings("unused")
        private final String connection = "not-a-connection";

        private MismatchedTypesWithParent(FakeConnection parentConnection) {
            super(parentConnection);
        }

        @SuppressWarnings("unused")
        public String getConnection() {
            return "wrong-return-type";
        }
    }

    private static final class MismatchedOnlyListener {
        @SuppressWarnings("unused")
        private final Object connection = new Object();

        @SuppressWarnings("unused")
        public Object getConnection() {
            return new Object();
        }
    }

    private static final class MissingMembersListener {
        @SuppressWarnings("unused")
        private final int unrelated = 42;
    }

    private static final class ThrowingMethodListener {
        public FakeConnection getConnection() {
            throw new IllegalStateException("boom");
        }
    }

    @Test
    void returnsNullForNullListener() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        assertNull(accessor.get(null));
    }

    @Test
    void resolvesConcreteGetConnectionMethod() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        FakeConnection connection = new FakeConnection();
        assertSame(connection, accessor.get(new MethodListener119(connection)));
        assertNull(accessor.get(new MethodListener119(null)));

        SubConnection sub = new SubConnection();
        assertSame(sub, accessor.get(new SubtypeMethodListener(sub)));
    }

    @Test
    void resolvesPrivateConnectionField() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        FakeConnection connection = new FakeConnection();
        assertSame(connection, accessor.get(new PrivateFieldListener1201(connection)));
        assertNull(accessor.get(new PrivateFieldListener1201(null)));
    }

    @Test
    void resolvesSuperclassConnectionField() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        FakeConnection first = new FakeConnection();
        FakeConnection second = new FakeConnection();
        assertSame(first, accessor.get(new GamePacketListener1202(first)));
        assertSame(second, accessor.get(new GamePacketListener1202(second)));
    }

    @Test
    void prefersGetConnectionOverFieldOnSameClass() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        FakeConnection fieldValue = new FakeConnection();
        FakeConnection methodValue = new FakeConnection();
        assertSame(methodValue, accessor.get(new MethodBeatsFieldListener(fieldValue, methodValue)));
    }

    @Test
    void skipsMismatchedTypesAndFallsThroughToSuperclass() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        FakeConnection parentConnection = new FakeConnection();
        assertSame(parentConnection, accessor.get(new MismatchedTypesWithParent(parentConnection)));
        assertNull(accessor.get(new MismatchedOnlyListener()));
    }

    @Test
    void returnsNullForMissingMembersAndRuntimeInvocationErrors() {
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class);
        assertNull(accessor.get(new MissingMembersListener()));
        assertNull(accessor.get(new ThrowingMethodListener()));
    }

    @Test
    void cachesResolvedAccessorPerRuntimeClassWithoutRescanning() {
        List<Class<?>> resolved = new ArrayList<>();
        ConnectionAccessor<FakeConnection> accessor = new ConnectionAccessor<>(FakeConnection.class, resolved::add);

        FakeConnection connA = new FakeConnection();
        FakeConnection connB = new FakeConnection();
        GamePacketListener1202 listenerA = new GamePacketListener1202(connA);
        GamePacketListener1202 listenerB = new GamePacketListener1202(connB);
        for (int i = 0; i < 25; i++) {
            assertSame(connA, accessor.get(listenerA));
            assertSame(connB, accessor.get(listenerB));
        }
        assertEquals(List.of(GamePacketListener1202.class), resolved);

        MissingMembersListener missing = new MissingMembersListener();
        for (int i = 0; i < 25; i++) {
            assertNull(accessor.get(missing));
        }
        assertEquals(List.of(GamePacketListener1202.class, MissingMembersListener.class), resolved);

        FakeConnection proxyConn = new FakeConnection();
        CustomProxyListener proxy = new CustomProxyListener(proxyConn);
        for (int i = 0; i < 10; i++) {
            assertSame(proxyConn, accessor.get(proxy));
        }
        assertEquals(
                List.of(GamePacketListener1202.class, MissingMembersListener.class, CustomProxyListener.class),
                resolved);
    }
}
