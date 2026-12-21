package dev.quarkos.villagerreroller.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfessionPicksTest {
    @BeforeEach
    @AfterEach
    void resetCache() {
        PickFiles.invalidate();
        ProfessionPicks.resetLoadCount();
    }
    @Test
    void picksSurviveANewLoadAndKeepEachProfession() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        ProfessionPicks picks = new ProfessionPicks();
        Set<String> librarian = catalog("enchant:minecraft:mending:1", "enchant:minecraft:efficiency:5");
        Map<String, Integer> librarianPrices = new LinkedHashMap<>();
        librarianPrices.put("enchant:minecraft:mending:1", 14);
        librarianPrices.put("enchant:minecraft:efficiency:5", Integer.MAX_VALUE);
        picks.replaceCatalog("minecraft:librarian", librarian, librarianPrices);

        Set<String> farmer = catalog("buy:minecraft:bread:1:1");
        picks.replaceCatalog("minecraft:farmer", farmer, Map.of("buy:minecraft:bread:1:1", 4));
        assertTrue(picks.save(file));

        ProfessionPicks restored = ProfessionPicks.load(file);
        assertEquals(14, restored.picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(Integer.MAX_VALUE, restored.picks("minecraft:librarian").get("enchant:minecraft:efficiency:5"));
        assertEquals(4, restored.picks("minecraft:farmer").get("buy:minecraft:bread:1:1"));
        assertTrue(Files.readString(file).contains("\"version\": 1"));
    }

    @Test
    void replacingOneCatalogKeepsOtherLevelsAndProfessions() {
        ProfessionPicks picks = new ProfessionPicks();
        picks.replaceCatalog(
                "minecraft:librarian",
                catalog("enchant:minecraft:mending:1", "buy:minecraft:bookshelf:1:9"),
                Map.of(
                        "enchant:minecraft:mending:1", 10,
                        "buy:minecraft:bookshelf:1:9", 9,
                        "enchant:minecraft:efficiency:5", 64
                )
        );
        // A higher level's book is not on this catalog, so it has to be stored beside it.
        Map<String, Integer> withLevelFive = new LinkedHashMap<>(picks.picks("minecraft:librarian"));
        withLevelFive.put("enchant:minecraft:sharpness:5", 40);
        picks.replaceCatalog(
                "minecraft:librarian",
                catalog("enchant:minecraft:mending:1", "buy:minecraft:bookshelf:1:9", "enchant:minecraft:sharpness:5"),
                withLevelFive
        );
        picks.replaceCatalog(
                "minecraft:farmer",
                catalog("buy:minecraft:bread:1:1"),
                Map.of("buy:minecraft:bread:1:1", 3)
        );

        picks.replaceCatalog(
                "minecraft:librarian",
                catalog("enchant:minecraft:mending:1", "buy:minecraft:bookshelf:1:9"),
                Map.of("enchant:minecraft:mending:1", 12)
        );

        Map<String, Integer> librarian = picks.picks("minecraft:librarian");
        assertEquals(12, librarian.get("enchant:minecraft:mending:1"));
        assertFalse(librarian.containsKey("buy:minecraft:bookshelf:1:9"));
        assertEquals(40, librarian.get("enchant:minecraft:sharpness:5"));
        assertEquals(3, picks.picks("minecraft:farmer").get("buy:minecraft:bread:1:1"));
    }

    @Test
    void unreadableFileIsNotOverwritten() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        Files.writeString(file, "{");
        ProfessionPicks broken = ProfessionPicks.load(file);
        assertFalse(broken.readable());
        assertTrue(broken.picks("minecraft:librarian").isEmpty());
        broken.replaceCatalog("minecraft:librarian", catalog("buy:minecraft:bread:1:1"), Map.of("buy:minecraft:bread:1:1", 1));
        assertFalse(broken.save(file));
        assertEquals("{", Files.readString(file));
    }

    @Test
    void quotedTradeIdsRoundTrip() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        ProfessionPicks picks = new ProfessionPicks();
        String id = "mod:trade\"quoted";
        picks.replaceCatalog("mod:profession", catalog(id), Map.of(id, 8));
        assertTrue(picks.save(file));
        assertEquals(8, ProfessionPicks.load(file).picks("mod:profession").get(id));
    }

    @Test
    void fitPriceClampsASavedCeilingIntoTheCurrentRow() {
        assertEquals(0, ProfessionPicks.fitPrice(0, 5, 19, true));
        assertEquals(5, ProfessionPicks.fitPrice(2, 5, 19, true));
        assertEquals(12, ProfessionPicks.fitPrice(12, 5, 19, true));
        assertEquals(19, ProfessionPicks.fitPrice(40, 5, 19, true));
        assertEquals(Integer.MAX_VALUE, ProfessionPicks.fitPrice(Integer.MAX_VALUE, 5, 19, true));
        assertEquals(Integer.MAX_VALUE, ProfessionPicks.fitPrice(3, 1, 1, false));
    }

    @Test
    void pickFilesCachesRepeatedReadsAndMetadataRefreshes() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-cache");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        ProfessionPicks initial = new ProfessionPicks();
        initial.replaceCatalog("minecraft:librarian", catalog("enchant:minecraft:mending:1"),
                Map.of("enchant:minecraft:mending:1", 12));
        assertTrue(initial.save(file));

        PickFiles.invalidate();
        ProfessionPicks.resetLoadCount();

        ProfessionPicks first = PickFiles.picks(file);
        assertEquals(12, first.picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(1L, ProfessionPicks.loadCount());

        for (int i = 0; i < 100; i++) {
            assertEquals(12, PickFiles.picks(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
            assertEquals(12, PickFiles.refresh(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        }
        assertEquals(1L, ProfessionPicks.loadCount());
    }

    @Test
    void writePickAndDirectSaveUpdateCacheWithoutReloading() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-write");
        Path file = dir.resolve(PickFiles.FILE_NAME);

        // Prime cache on missing file (1 load).
        assertTrue(PickFiles.picks(file).picks("minecraft:librarian").isEmpty());
        assertEquals(1L, ProfessionPicks.loadCount());

        // Write-through via PickFiles.writePick updates cache with zero extra disk loads.
        assertTrue(PickFiles.writePick(file, "minecraft:librarian", "enchant:minecraft:mending:1", 14));
        assertEquals(14, PickFiles.picks(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(14, PickFiles.refresh(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(1L, ProfessionPicks.loadCount());

        // Removing a pick updates cache immediately.
        assertTrue(PickFiles.writePick(file, "minecraft:librarian", "enchant:minecraft:mending:1", 0));
        assertTrue(PickFiles.picks(file).picks("minecraft:librarian").isEmpty());
        assertEquals(1L, ProfessionPicks.loadCount());

        // Direct ProfessionPicks.save notifies PickFiles and isolates cached copy from later mutations.
        ProfessionPicks direct = new ProfessionPicks();
        direct.replaceCatalog("minecraft:farmer", catalog("buy:minecraft:bread:1:1"),
                Map.of("buy:minecraft:bread:1:1", 5));
        assertTrue(direct.save(file));
        direct.replaceCatalog("minecraft:farmer", catalog("buy:minecraft:bread:1:1"),
                Map.of("buy:minecraft:bread:1:1", 99));

        assertEquals(5, PickFiles.picks(file).picks("minecraft:farmer").get("buy:minecraft:bread:1:1"));
        assertEquals(5, PickFiles.refresh(file).picks("minecraft:farmer").get("buy:minecraft:bread:1:1"));
        assertEquals(1L, ProfessionPicks.loadCount());
    }

    @Test
    void failedWriteDoesNotMutateCachedPicks() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-fail");
        // Using a directory path makes save() fail on Files.move without corrupting cached state.
        Path targetDir = dir.resolve("occupied-as-dir");
        Files.createDirectory(targetDir);

        ProfessionPicks cached = PickFiles.picks(targetDir);
        assertTrue(cached.picks("minecraft:librarian").isEmpty());
        assertFalse(PickFiles.writePick(targetDir, "minecraft:librarian", "enchant:minecraft:mending:1", 10));
        assertTrue(PickFiles.picks(targetDir).picks("minecraft:librarian").isEmpty());
    }

    @Test
    void refreshDetectsExternalEditsAndFileDeletion() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-ext");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        assertTrue(PickFiles.writePick(file, "minecraft:librarian", "enchant:minecraft:mending:1", 16));
        ProfessionPicks.resetLoadCount();

        // Simulate an external editor changing both content and modification time.
        String externalJson = "{\n  \"version\": 1,\n  \"professions\": {\n"
                + "    \"minecraft:librarian\": {\n      \"enchant:minecraft:mending:1\": 10\n    }\n  }\n}\n";
        Files.writeString(file, externalJson);
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().plusSeconds(10)));

        // Zero-I/O picks() still returns cached value until refresh() is called.
        assertEquals(16, PickFiles.picks(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(0L, ProfessionPicks.loadCount());

        // refresh() detects the metadata change and reloads once.
        assertEquals(10, PickFiles.refresh(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(1L, ProfessionPicks.loadCount());

        // Deleting the file is detected by refresh(), and subsequent refreshes hit the cache.
        Files.delete(file);
        ProfessionPicks afterDelete = PickFiles.refresh(file);
        assertTrue(afterDelete.readable());
        assertTrue(afterDelete.picks("minecraft:librarian").isEmpty());
        assertEquals(2L, ProfessionPicks.loadCount());

        assertTrue(PickFiles.refresh(file).picks("minecraft:librarian").isEmpty());
        assertEquals(2L, ProfessionPicks.loadCount());
    }

    @Test
    void unreadableFileBlocksWritesAndRecoversWhenFixedExternally() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-broken");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        Files.writeString(file, "{");

        ProfessionPicks broken = PickFiles.refresh(file);
        assertFalse(broken.readable());
        assertEquals(1L, ProfessionPicks.loadCount());

        // writePick must refuse to overwrite an unreadable file and leave it intact.
        assertFalse(PickFiles.writePick(file, "minecraft:librarian", "enchant:minecraft:mending:1", 12));
        assertEquals("{", Files.readString(file));
        assertFalse(PickFiles.picks(file).readable());
        assertEquals(1L, ProfessionPicks.loadCount());

        // Fixing the file externally lets refresh() recover.
        Files.writeString(file, "{\n  \"version\": 1,\n  \"professions\": {\n"
                + "    \"minecraft:librarian\": {\n      \"enchant:minecraft:mending:1\": 11\n    }\n  }\n}\n");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().plusSeconds(10)));

        ProfessionPicks recovered = PickFiles.refresh(file);
        assertTrue(recovered.readable());
        assertEquals(11, recovered.picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(2L, ProfessionPicks.loadCount());
    }

    @Test
    void invalidateForcesReloadOnNextRead() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-inv");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        assertTrue(PickFiles.writePick(file, "minecraft:librarian", "enchant:minecraft:mending:1", 15));
        ProfessionPicks.resetLoadCount();

        assertEquals(15, PickFiles.picks(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(0L, ProfessionPicks.loadCount());

        PickFiles.invalidate();
        assertEquals(15, PickFiles.picks(file).picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        assertEquals(1L, ProfessionPicks.loadCount());
    }

    @Test
    void tenThousandRepeatedPicksReadsPerformSingleDiskLoad() throws IOException {
        Path dir = Files.createTempDirectory("villager-reroller-picks-bench");
        Path file = dir.resolve(PickFiles.FILE_NAME);
        ProfessionPicks seed = new ProfessionPicks();
        seed.replaceCatalog("minecraft:librarian",
                catalog("enchant:minecraft:mending:1", "enchant:minecraft:efficiency:5"),
                Map.of("enchant:minecraft:mending:1", 10, "enchant:minecraft:efficiency:5", 24));
        assertTrue(seed.save(file));

        PickFiles.invalidate();
        ProfessionPicks.resetLoadCount();

        for (int i = 0; i < 10_000; i++) {
            ProfessionPicks picks = PickFiles.picks(file);
            assertEquals(10, picks.picks("minecraft:librarian").get("enchant:minecraft:mending:1"));
        }
        assertEquals(1L, ProfessionPicks.loadCount(),
                "Expected 10,000 repeated PickFiles.picks() calls to perform exactly 1 disk load");
    }

    private static Set<String> catalog(String... ids) {
        Set<String> catalog = new LinkedHashSet<>();
        for (String id : ids) {
            catalog.add(id);
        }
        return catalog;
    }
}
