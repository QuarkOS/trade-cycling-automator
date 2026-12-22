package dev.quarkos.villagerreroller.net;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;
import java.lang.reflect.Method;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Resolves and caches a {@code Connection} accessor per packet listener runtime class.
 * {@code ClassValue} releases entries automatically if a listener classloader unloads.
 */
final class ConnectionAccessor<T> {
    @FunctionalInterface
    private interface Accessor<T> {
        T extract(Object listener) throws ReflectiveOperationException;
    }

    private final Class<T> connectionType;
    private final Accessor<T> missing = listener -> null;
    private final ClassValue<Accessor<T>> cache;

    ConnectionAccessor(Class<T> connectionType) {
        this(connectionType, null);
    }

    ConnectionAccessor(Class<T> connectionType, Consumer<Class<?>> onResolve) {
        this.connectionType = Objects.requireNonNull(connectionType, "connectionType");
        this.cache = new ClassValue<>() {
            @Override
            protected Accessor<T> computeValue(Class<?> type) {
                if (onResolve != null) {
                    onResolve.accept(type);
                }
                return resolve(type);
            }
        };
    }

    T get(Object listener) {
        if (listener == null) {
            return null;
        }
        try {
            return cache.get(listener.getClass()).extract(listener);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private Accessor<T> resolve(Class<?> listenerType) {
        Class<?> type = listenerType;
        while (type != null && type != Object.class) {
            try {
                Method method = type.getDeclaredMethod("getConnection");
                if (connectionType.isAssignableFrom(method.getReturnType())) {
                    method.setAccessible(true);
                    return listener -> connectionType.cast(method.invoke(listener));
                }
            } catch (ReflectiveOperationException | InaccessibleObjectException | SecurityException ignored) {
                // This class has no accessible getConnection. The field is the next candidate.
            }
            try {
                Field field = type.getDeclaredField("connection");
                if (connectionType.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    return listener -> connectionType.cast(field.get(listener));
                }
            } catch (ReflectiveOperationException | InaccessibleObjectException | SecurityException ignored) {
                // Declared on a superclass from 1.20.2 onward, or inaccessible.
            }
            type = type.getSuperclass();
        }
        return missing;
    }
}
