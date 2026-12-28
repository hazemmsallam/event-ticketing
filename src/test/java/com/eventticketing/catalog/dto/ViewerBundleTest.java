package com.eventticketing.catalog.dto;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ViewerBundleTest {
    @Test
    void existingV1ScenesRetainTheSameNamesAndSupportBothStartModes() {
        for (String key : List.of("standard", "custom", "auditorium", "ballroom", "roman",
                "stadium", "custom-stadium", "custom-hall")) {
            assertTrue(ViewerBundle.supports(key));
            assertEquals(key, ViewerBundle.select(true, false, key, 1));
            assertEquals(key, ViewerBundle.select(false, true, key, 1));
            assertEquals(key, ViewerBundle.select(true, true, key, 1));
            assertEquals("plan", ViewerBundle.select(false, false, key, 1));
            assertNull(ViewerBundle.select(false, true, key, null));
            assertNull(ViewerBundle.select(true, false, key, 2));
        }
    }

    @Test
    void legacyAndUnknownScenesDoNotAcquireAProfileByGuessing() {
        assertTrue(ViewerBundle.supports("plan"));
        assertFalse(ViewerBundle.supports(null));
        assertEquals("plan", ViewerBundle.select(false, false, null, null));
        assertEquals("plan", ViewerBundle.select(false, false, "future", 2));
        assertNull(ViewerBundle.select(true, false, null, null));
        assertNull(ViewerBundle.select(true, false, "plan", 1));
        assertNull(ViewerBundle.select(false, true, "standard", 0));
        for (String key : List.of("", "future", "Roman", "../stadium", "stadium.bin")) {
            assertFalse(ViewerBundle.supports(key));
            assertNull(ViewerBundle.select(true, false, key, 1));
        }
    }
}
