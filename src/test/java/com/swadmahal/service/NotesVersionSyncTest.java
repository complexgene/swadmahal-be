package com.swadmahal.service;

import com.swadmahal.repository.MenuConfigRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class NotesVersionSyncTest {

    @TempDir Path dir;

    private CustomerVersionService service(Path notes, String play) {
        var s = new CustomerVersionService(Mockito.mock(MenuConfigRepository.class));
        ReflectionTestUtils.setField(s, "whatsNewPath", notes.toString());
        ReflectionTestUtils.setField(s, "notesSyncEnabled", true);
        ReflectionTestUtils.setField(s, "playCache", play);
        ReflectionTestUtils.setField(s, "playCacheAt", System.currentTimeMillis());
        return s;
    }

    @Test
    void websiteAheadOfPlay_notesOfferPlayVersion_websiteKept() throws Exception {
        Path p = dir.resolve("whats-new.json");
        Files.writeString(p, "{\n  \"version\": \"1.0.48\",\n  \"items\": []\n}");
        var s = service(p, "1.0.47");
        s.syncNotesVersion();
        String json = Files.readString(p);
        assertTrue(json.contains("\"version\": \"1.0.47\""), json);
        assertTrue(json.contains("\"websiteVersion\": \"1.0.48\""), json);
        assertEquals("1.0.48", s.websiteVersion());
        assertEquals("1.0.48", s.latestFor(CustomerVersionService.Store.WEB));
        assertEquals("1.0.47", s.latestFor(CustomerVersionService.Store.PLAY));
        assertEquals("1.0.47", s.latestFor(CustomerVersionService.Store.ANDROID_UNKNOWN));
    }

    @Test
    void playCatchesUp_notesRiseByThemselves() throws Exception {
        Path p = dir.resolve("whats-new.json");
        Files.writeString(p, "{\n  \"version\": \"1.0.47\",\n  \"websiteVersion\": \"1.0.48\",\n  \"items\": []\n}");
        service(p, "1.0.48").syncNotesVersion();
        assertTrue(Files.readString(p).contains("\"version\": \"1.0.48\""));
    }

    @Test
    void lower() {
        assertEquals("1.0.47", CustomerVersionService.lower("1.0.48", "1.0.47"));
        assertEquals("1.0.9", CustomerVersionService.lower("1.0.10", "1.0.9"));
        assertEquals("1.0.48", CustomerVersionService.lower("1.0.48", null));
        assertNull(CustomerVersionService.lower(null, ""));
    }
}
