package dev.quarkos.villagerreroller.picker;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Session-scoped cache for per-tier {@link TradeEntry} lists.
 * Holds only weak references to the active level, registry access, and language instance
 * so unloaded worlds and registries can be garbage-collected cleanly.
 */
final class TradeCatalogCache {
    private static final WeakReference<Object> EMPTY_REF = new WeakReference<>(null);

    private WeakReference<Object> levelRef = EMPTY_REF;
    private WeakReference<Object> registryRef = EMPTY_REF;
    private WeakReference<Object> languageRef = EMPTY_REF;
    private String activeLanguageCode;
    private boolean activeTradeRebalance;
    private final Map<TierKey, List<TradeEntry>> entries = new HashMap<>();

    synchronized List<TradeEntry> getOrCompute(
            Object level,
            Object registryAccess,
            Object languageInstance,
            String languageCode,
            boolean tradeRebalance,
            TierKey key,
            Supplier<List<TradeEntry>> loader
    ) {
        if (!matchesScope(level, registryAccess, languageInstance, languageCode, tradeRebalance)) {
            resetScope(level, registryAccess, languageInstance, languageCode, tradeRebalance);
        }
        List<TradeEntry> cached = entries.get(key);
        if (cached != null) {
            return cached;
        }
        List<TradeEntry> loaded = loader.get();
        List<TradeEntry> immutable = loaded == null || loaded.isEmpty() ? List.of() : List.copyOf(loaded);
        entries.put(key, immutable);
        return immutable;
    }

    synchronized void clear() {
        if (!entries.isEmpty()) {
            entries.clear();
        }
        levelRef = EMPTY_REF;
        registryRef = EMPTY_REF;
        languageRef = EMPTY_REF;
        activeLanguageCode = null;
        activeTradeRebalance = false;
    }

    synchronized int size() {
        return entries.size();
    }

    private boolean matchesScope(
            Object level,
            Object registryAccess,
            Object languageInstance,
            String languageCode,
            boolean tradeRebalance
    ) {
        return levelRef.get() == level
                && registryRef.get() == registryAccess
                && languageRef.get() == languageInstance
                && Objects.equals(activeLanguageCode, languageCode)
                && activeTradeRebalance == tradeRebalance;
    }

    private void resetScope(
            Object level,
            Object registryAccess,
            Object languageInstance,
            String languageCode,
            boolean tradeRebalance
    ) {
        entries.clear();
        levelRef = level == null ? EMPTY_REF : new WeakReference<>(level);
        registryRef = registryAccess == null ? EMPTY_REF : new WeakReference<>(registryAccess);
        languageRef = languageInstance == null ? EMPTY_REF : new WeakReference<>(languageInstance);
        activeLanguageCode = languageCode;
        activeTradeRebalance = tradeRebalance;
    }

    static int clampTier(int villagerLevel) {
        return Math.max(1, Math.min(5, villagerLevel));
    }

    record TierKey(String professionId, String villagerTypeId, boolean allTypes, int tier) {
        TierKey {
            professionId = professionId == null ? "" : professionId;
            villagerTypeId = allTypes || villagerTypeId == null ? "" : villagerTypeId;
            tier = clampTier(tier);
        }
    }
}
