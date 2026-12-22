package dev.quarkos.villagerreroller.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RerollHostPermissionsTest {
    private static final AtomicInteger PRESENT_INVOCATIONS = new AtomicInteger();
    private static boolean presentResult = true;

    private static final AtomicInteger THROWING_INVOCATIONS = new AtomicInteger();
    private static final AtomicInteger NON_BOOLEAN_INVOCATIONS = new AtomicInteger();

    public static final class PresentPermissions {
        public static boolean check(Object entity, String permission, int opLevel) {
            PRESENT_INVOCATIONS.incrementAndGet();
            return presentResult && "villager_reroller.reroll".equals(permission) && opLevel == 2;
        }
    }

    public static final class ThrowingPermissions {
        public static boolean check(Object entity, String permission, int opLevel) {
            THROWING_INVOCATIONS.incrementAndGet();
            throw new IllegalStateException("permissions provider failure");
        }
    }

    public static final class NonBooleanPermissions {
        public static Object check(Object entity, String permission, int opLevel) {
            NON_BOOLEAN_INVOCATIONS.incrementAndGet();
            return "not-a-boolean";
        }
    }

    public static final class FailingLinkagePermissions {
        static {
            if (true) {
                throw new LinkageError("simulated linkage failure");
            }
        }

        public static boolean check(Object entity, String permission, int opLevel) {
            return true;
        }
    }

    @BeforeEach
    void resetCounters() {
        PRESENT_INVOCATIONS.set(0);
        presentResult = true;
        THROWING_INVOCATIONS.set(0);
        NON_BOOLEAN_INVOCATIONS.set(0);
    }

    @Test
    void skipsLookupWhenPermissionNotRequired() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger fallbacks = new AtomicInteger();
        RerollHost.PermissionsCheckResolver resolver = new RerollHost.PermissionsCheckResolver(() -> {
            lookups.incrementAndGet();
            return RerollHost.resolvePermissionsCheck(PresentPermissions.class.getName(), Object.class);
        });

        assertTrue(resolver.permitted(false, null, "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return false;
        }));
        assertEquals(0, lookups.get());
        assertEquals(0, fallbacks.get());
        assertEquals(0, PRESENT_INVOCATIONS.get());
    }

    @Test
    void cachesMissingClassLookupOnceAndFallsBackToOpLevel() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger fallbacks = new AtomicInteger();
        RerollHost.PermissionsCheckResolver resolver = new RerollHost.PermissionsCheckResolver(() -> {
            lookups.incrementAndGet();
            return RerollHost.resolvePermissionsCheck("com.example.missing.Permissions", Object.class);
        });

        assertTrue(resolver.permitted(true, null, "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return true;
        }));
        assertFalse(resolver.permitted(true, null, "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return false;
        }));
        assertTrue(resolver.permitted(true, null, "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return true;
        }));

        assertEquals(1, lookups.get());
        assertEquals(3, fallbacks.get());
    }

    @Test
    void cachesPresentClassLookupOnceAndInvokesCachedMethod() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger fallbacks = new AtomicInteger();
        RerollHost.PermissionsCheckResolver resolver = new RerollHost.PermissionsCheckResolver(() -> {
            lookups.incrementAndGet();
            return RerollHost.resolvePermissionsCheck(PresentPermissions.class.getName(), Object.class);
        });

        presentResult = true;
        assertTrue(resolver.permitted(true, new Object(), "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return false;
        }));

        presentResult = false;
        assertFalse(resolver.permitted(true, new Object(), "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return true;
        }));

        assertEquals(1, lookups.get());
        assertEquals(2, PRESENT_INVOCATIONS.get());
        assertEquals(0, fallbacks.get());
    }

    @Test
    void fallsBackToOpLevelWhenInvocationThrows() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger fallbacks = new AtomicInteger();
        RerollHost.PermissionsCheckResolver resolver = new RerollHost.PermissionsCheckResolver(() -> {
            lookups.incrementAndGet();
            return RerollHost.resolvePermissionsCheck(ThrowingPermissions.class.getName(), Object.class);
        });

        assertTrue(resolver.permitted(true, new Object(), "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return true;
        }));
        assertFalse(resolver.permitted(true, new Object(), "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return false;
        }));

        assertEquals(1, lookups.get());
        assertEquals(2, THROWING_INVOCATIONS.get());
        assertEquals(2, fallbacks.get());
    }

    @Test
    void fallsBackToOpLevelWhenMethodReturnsNonBoolean() {
        AtomicInteger lookups = new AtomicInteger();
        AtomicInteger fallbacks = new AtomicInteger();
        RerollHost.PermissionsCheckResolver resolver = new RerollHost.PermissionsCheckResolver(() -> {
            lookups.incrementAndGet();
            return RerollHost.resolvePermissionsCheck(NonBooleanPermissions.class.getName(), Object.class);
        });

        assertTrue(resolver.permitted(true, new Object(), "villager_reroller.reroll", 2, () -> {
            fallbacks.incrementAndGet();
            return true;
        }));

        assertEquals(1, lookups.get());
        assertEquals(1, NON_BOOLEAN_INVOCATIONS.get());
        assertEquals(1, fallbacks.get());
    }

    @Test
    void treatsLinkageErrorAsAbsentPermissionsClass() {
        assertNull(RerollHost.resolvePermissionsCheck(FailingLinkagePermissions.class.getName(), Object.class));
    }
}
