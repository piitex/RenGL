package me.piitex.engine.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FormIDRegistryTest {
    record Goblin() {}
    record Orc() {}

    @Test
    void categoryCodesDoNotDependOnOrder() {
        FormIDRegistry first = new FormIDRegistry(Namespace.GAME_LOGIC);
        first.generate(Orc.class);
        FormID goblinA = first.generate(Goblin.class);

        FormIDRegistry second = new FormIDRegistry(Namespace.GAME_LOGIC);
        FormID goblinB = second.generate(Goblin.class);
        second.generate(Orc.class);

        assertEquals(goblinA.rawValue(), goblinB.rawValue());
        assertEquals(goblinA, goblinB);
    }

    @Test
    void hashIsFixed() {
        // Saved IDs depend on these exact values; changing the hash breaks every save file.
        assertEquals(0x65301D, FormIDRegistry.hash("me.piitex.engine.ui.overlays.TextOverlay"));
        assertEquals(0xE3CBE3, FormIDRegistry.hash("Goblin"));
        FormID id = new FormIDRegistry(Namespace.GAME_LOGIC).generate("Goblin");
        assertEquals(0x02E3CBE300000001L, id.rawValue());
        assertEquals("0x02E3CBE300000001", id.toHexString());
        assertEquals(id.rawValue(), Long.decode(id.toHexString()));
    }

    @Test
    void restoreRoundTripsAndReservesIds() {
        FormIDRegistry saving = new FormIDRegistry(Namespace.GAME_LOGIC);
        FormID a = saving.generate(Goblin.class);
        FormID b = saving.generate(Goblin.class);
        FormID c = saving.generate(Goblin.class);

        FormIDRegistry loading = new FormIDRegistry(Namespace.GAME_LOGIC);
        loading.register(Goblin.class);
        FormID c2 = loading.restore(c.rawValue());
        FormID a2 = loading.restore(a.rawValue());
        assertEquals(c, c2);
        assertEquals(a, a2);
        assertEquals("GAME_LOGIC:Goblin#3", c2.getLabel());

        // 1 and 3 are taken, so new ones are 2, then 4.
        assertEquals(2, loading.generate(Goblin.class).getLocalId());
        assertEquals(4, loading.generate(Goblin.class).getLocalId());

        assertThrows(IllegalStateException.class, () -> loading.restore(a.rawValue()), "restored twice");
        assertThrows(IllegalStateException.class, () -> loading.restore(b.rawValue()), "2 was generated");
    }

    @Test
    void restoreBeforeTheClassIsSeen() {
        FormID saved = new FormIDRegistry(Namespace.GAME_LOGIC).generate(Goblin.class);
        FormIDRegistry loading = new FormIDRegistry(Namespace.GAME_LOGIC);
        FormID restored = loading.restore(saved.rawValue());
        assertEquals(saved, restored);
        assertTrue(restored.getLabel().startsWith("GAME_LOGIC:0x"), restored.getLabel());
        assertEquals(2, loading.generate(Goblin.class).getLocalId(), "the class takes over the restored category");

        FormIDRegistry registered = new FormIDRegistry(Namespace.GAME_LOGIC);
        registered.register(Goblin.class);
        assertEquals("GAME_LOGIC:Goblin#1", registered.restore(saved.rawValue()).getLabel());
    }

    @Test
    void restoreRejectsOtherNamespaces() {
        FormID element = new FormIDRegistry(Namespace.ELEMENT).generate(Goblin.class);
        FormIDRegistry game = new FormIDRegistry(Namespace.GAME_LOGIC);
        assertThrows(IllegalArgumentException.class, () -> game.restore(element.rawValue()));
    }

    @Test
    void resetAllowsLoadingAgain() {
        FormIDRegistry registry = new FormIDRegistry(Namespace.GAME_LOGIC);
        FormID id = registry.generate(Goblin.class);
        registry.reset();
        assertEquals(id, registry.restore(id.rawValue()));
        assertEquals(2, registry.generate(Goblin.class).getLocalId());
    }

    @Test
    void claimTakesAnExactId() {
        FormIDRegistry registry = new FormIDRegistry(Namespace.GAME_LOGIC);
        assertEquals(5, registry.claim(Goblin.class, 5).getLocalId());
        assertThrows(IllegalStateException.class, () -> registry.claim(Goblin.class, 5));
        assertThrows(IllegalArgumentException.class, () -> registry.claim(Goblin.class, 0));
        for (int expected : new int[]{1, 2, 3, 4, 6}) {
            assertEquals(expected, registry.generate(Goblin.class).getLocalId());
        }
        assertThrows(IllegalStateException.class, () -> registry.claim(Goblin.class, 2));
    }

    @Test
    void pinnedCategoryKeepsItsCode() {
        FormIDRegistry registry = new FormIDRegistry(Namespace.GAME_LOGIC);
        registry.pinCategory(Goblin.class, 7);
        FormID id = registry.generate(Goblin.class);
        assertEquals(7, id.getCategory());
        assertEquals("GAME_LOGIC:Goblin#1", id.getLabel());
        assertEquals(7, registry.pinCategory(Goblin.class, 7));
        assertThrows(IllegalStateException.class, () -> registry.pinCategory(Goblin.class, 8));
        assertThrows(IllegalStateException.class, () -> registry.pinCategory(Orc.class, 7));
    }

    @Test
    void clashingKeysFailLoudly() {
        FormIDRegistry registry = new FormIDRegistry(Namespace.GAME_LOGIC);
        registry.pinCategory("a", "a", FormIDRegistry.hash("b"));
        IllegalStateException clash = assertThrows(IllegalStateException.class, () -> registry.generate("b"));
        assertTrue(clash.getMessage().contains("pinCategory"), clash.getMessage());
    }
}
