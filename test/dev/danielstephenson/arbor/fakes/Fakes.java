package dev.danielstephenson.arbor.fakes;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

/**
 * Test doubles for arbor's API interfaces, with no game: a {@link #proxy} answers every method with a harmless
 * default (empty Optional, 0, false, "", empty list, and a further default proxy for any interface) unless a
 * handler overrides it by method name. {@link Mem} is an in-memory DataStore that can be made to fail.
 */
public final class Fakes {
    private Fakes() { }

    public interface Handler extends Function<Object[], Object> { }

    @SuppressWarnings("unchecked")
    public static <T> T proxy(Class<T> type, Map<String, Handler> handlers) {
        InvocationHandler h = (self, m, args) -> {
            Handler o = handlers.get(m.getName());
            if (o != null) {
                return o.apply(args == null ? new Object[0] : args);
            }
            return fallback(self, m, args);
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, h);
    }

    public static <T> T proxy(Class<T> type) {
        return proxy(type, Map.of());
    }

    private static Object fallback(Object self, Method m, Object[] args) throws Throwable {
        if (m.getDeclaringClass() == Object.class) {
            return switch (m.getName()) {
                case "toString" -> "fake";
                case "hashCode" -> System.identityHashCode(self);
                case "equals" -> self == args[0];
                default -> null;
            };
        }
        if (m.isDefault() && m.getReturnType() != void.class) {
            // let the interface's own default body run only when it is not a "needs a newer arbor" throw
            try {
                return java.lang.invoke.MethodHandles.privateLookupIn(m.getDeclaringClass(), java.lang.invoke.MethodHandles.lookup())
                        .unreflectSpecial(m, m.getDeclaringClass()).bindTo(self).invokeWithArguments(args == null ? new Object[0] : args);
            } catch (UnsupportedOperationException e) {
                // fall through to the default value
            }
        }
        Class<?> r = m.getReturnType();
        if (r == void.class) {
            return null;
        }
        if (r == boolean.class) {
            return false;
        }
        if (r == int.class) {
            return 0;
        }
        if (r == long.class) {
            return 0L;
        }
        if (r == double.class) {
            return 0.0;
        }
        if (r == float.class) {
            return 0f;
        }
        if (r == String.class) {
            return "";
        }
        if (r == Optional.class) {
            return Optional.empty();
        }
        if (r == List.class) {
            return List.of();
        }
        if (r == Set.class) {
            return Set.of();
        }
        if (r == Map.class) {
            return Map.of();
        }
        if (r.isInterface() && r != Runnable.class) {
            return proxy(r);
        }
        return null;
    }

    /** An in-memory DataStore with the same contract as arbor's: set/remove are all or nothing and may be made to throw. */
    public static final class Mem implements dev.danielstephenson.arbor.api.DataStore {
        public final TreeMap<String, String> values = new TreeMap<>();
        /** When positive, the n-th next write (set/remove/setAll/removeAll) throws and changes nothing; counts down. */
        public int failWriteIn;
        public int writes;
        public boolean unreadable;

        private void write() {
            writes++;
            if (failWriteIn > 0 && --failWriteIn == 0) {
                throw new java.io.UncheckedIOException("injected write failure", new java.io.IOException("disk full"));
            }
        }

        private void read() {
            if (unreadable) {
                throw new java.io.UncheckedIOException("injected read failure", new java.io.IOException("locked"));
            }
        }

        @Override public synchronized Optional<String> get(String key) { read(); return Optional.ofNullable(values.get(key)); }
        @Override public synchronized void set(String key, String value) {
            if (value == null) { remove(key); return; }
            if (!value.equals(values.get(key))) { write(); values.put(key, value); }
        }
        @Override public synchronized void remove(String key) { if (values.containsKey(key)) { write(); values.remove(key); } }
        @Override public synchronized Set<String> keys() { read(); return new TreeSet<>(values.keySet()); }
        @Override public synchronized void setAll(Map<String, String> changes) {
            write();
            for (var e : changes.entrySet()) {
                if (e.getValue() == null) { values.remove(e.getKey()); } else { values.put(e.getKey(), e.getValue()); }
            }
        }
        @Override public synchronized void removeAll(java.util.Collection<String> ks) { write(); ks.forEach(values::remove); }
    }

    /** Per-uuid stores that persist across lookups, like arbor's playerData / entityData. */
    public static final class Stores {
        public final Map<UUID, Mem> byId = new HashMap<>();
        public Mem of(UUID id) { return byId.computeIfAbsent(id, k -> new Mem()); }
    }

    public static List<Object> log() { return new ArrayList<>(); }
}
