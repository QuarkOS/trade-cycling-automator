package dev.quarkos.villagerreroller.config;

//? if forge {
/*import net.minecraftforge.fml.loading.FMLPaths;
*///?} else {
import net.fabricmc.loader.api.FabricLoader;
//?}

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Map;
import java.util.Set;

/**
 * Client file for the trade picker's saved targets. One file for every world.
 */
public final class PickFiles {
    public static final String FILE_NAME = "villager_reroller-picks.json";

    private static final Object LOCK = new Object();
    private static Path cachedPath;
    private static ProfessionPicks cachedPicks;
    private static FileStamp cachedStamp;

    private PickFiles() {
    }

    public static Path configFile() {
        //? if forge {
        /*return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
        *///?} else {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        //?}
    }

    /** Zero-I/O cached read for hot paths such as per-frame screen rendering. */
    public static ProfessionPicks picks() {
        return picks(configFile());
    }

    /** Reloads from disk only when the file path, existence, mtime, or size changed. */
    public static ProfessionPicks refresh() {
        return refresh(configFile());
    }

    /** Clears the in-memory cache so the next read reloads from disk. */
    public static void invalidate() {
        synchronized (LOCK) {
            cachedPath = null;
            cachedPicks = null;
            cachedStamp = null;
        }
    }

    static ProfessionPicks picks(Path file) {
        if (file == null) {
            return new ProfessionPicks();
        }
        Path key = normalize(file);
        synchronized (LOCK) {
            if (cachedPicks != null && key.equals(cachedPath)) {
                return cachedPicks;
            }
            return loadIntoCache(key, stamp(key));
        }
    }

    static ProfessionPicks refresh(Path file) {
        if (file == null) {
            return new ProfessionPicks();
        }
        Path key = normalize(file);
        synchronized (LOCK) {
            FileStamp current = stamp(key);
            if (cachedPicks != null && key.equals(cachedPath) && current.equals(cachedStamp)) {
                return cachedPicks;
            }
            return loadIntoCache(key, current);
        }
    }

    /** Updates one target while preserving saved choices outside this screen. */
    public static boolean writePick(String profession, String tradeId, int ceiling) {
        return writePick(configFile(), profession, tradeId, ceiling);
    }

    static boolean writePick(Path file, String profession, String tradeId, int ceiling) {
        if (file == null) {
            return false;
        }
        synchronized (LOCK) {
            ProfessionPicks updated = refresh(file).copy();
            updated.replaceCatalog(profession, Set.of(tradeId),
                    ceiling > 0 ? Map.of(tradeId, ceiling) : Map.of());
            return updated.save(file);
        }
    }

    static void onSaved(Path file, ProfessionPicks saved) {
        if (file == null || saved == null) {
            return;
        }
        Path key = normalize(file);
        synchronized (LOCK) {
            cachedPath = key;
            cachedPicks = saved.copy();
            cachedStamp = stamp(key);
        }
    }

    private static ProfessionPicks loadIntoCache(Path key, FileStamp current) {
        ProfessionPicks loaded = ProfessionPicks.load(key);
        cachedPath = key;
        cachedPicks = loaded;
        cachedStamp = current;
        return loaded;
    }

    private static Path normalize(Path file) {
        return file.toAbsolutePath().normalize();
    }

    private static FileStamp stamp(Path file) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
            if (!attrs.isRegularFile()) {
                return FileStamp.MISSING;
            }
            return new FileStamp(true, attrs.lastModifiedTime(), attrs.size());
        } catch (IOException e) {
            return FileStamp.MISSING;
        }
    }

    private record FileStamp(boolean exists, FileTime modified, long size) {
        private static final FileStamp MISSING = new FileStamp(false, null, -1L);
    }
}
