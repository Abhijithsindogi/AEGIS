package org.aegis;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CapParserTest {
    private static final String CAP = """
        <?xml version="1.0" encoding="UTF-8"?>
        <alert xmlns="urn:oasis:names:tc:emergency:cap:1.2">
          <identifier>test-cap-1</identifier><sender>test@example.invalid</sender>
          <sent>2026-12-12T08:00:00Z</sent><status>Actual</status><msgType>Alert</msgType><scope>Public</scope>
          <info>
            <event>Heavy Rain</event><severity>Severe</severity><urgency>Immediate</urgency>
            <certainty>Likely</certainty><effective>2026-12-12T08:00:00Z</effective>
            <expires>2026-12-12T20:00:00Z</expires><areaDesc>Dakshina Kannada</areaDesc>
            <instruction>Follow local authority instructions.</instruction>
          </info>
        </alert>
        """;

    @Test void parsesRealCapShapeAndKeepsProvenance() throws Exception {
        var alert = CapParser.parse(CAP.getBytes(StandardCharsets.UTF_8),
            "https://sachet.ndma.gov.in/cap_public_website/FetchXMLFile?identifier=1");
        assertNotNull(alert);
        assertEquals("test-cap-1", alert.id());
        assertEquals("Heavy Rain", alert.event());
        assertEquals("Severe", alert.severity());
        assertEquals(Instant.parse("2026-12-12T20:00:00Z"), alert.expires());
        assertEquals("Dakshina Kannada", alert.area());
    }

    @Test void rejectsDoctypeAndNonCap() {
        assertThrows(Exception.class, () -> CapParser.parse(
            "<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///etc/passwd'>]><alert>&e;</alert>"
                .getBytes(StandardCharsets.UTF_8), "https://sachet.ndma.gov.in/x"));
        assertThrows(Exception.class, () -> CapParser.parse(
            "<alert><identifier>x</identifier></alert>".getBytes(StandardCharsets.UTF_8),
            "https://sachet.ndma.gov.in/x"));
    }

    @Test void ignoresNonPublicOrExerciseMessages() throws Exception {
        String exercise = CAP.replace("<status>Actual</status>", "<status>Exercise</status>");
        assertNull(CapParser.parse(exercise.getBytes(StandardCharsets.UTF_8),
            "https://sachet.ndma.gov.in/cap_public_website/FetchXMLFile?identifier=2"));
    }

    @Test void rejectsUntrustedFeedHost() {
        assertThrows(IllegalArgumentException.class,
            () -> AlertIngestor.requireAllowed("https://example.com/alerts.xml"));
        assertThrows(IllegalArgumentException.class,
            () -> AlertIngestor.requireAllowed("http://sachet.ndma.gov.in/alerts.xml"));
        assertDoesNotThrow(() -> AlertIngestor.requireAllowed(AlertIngestor.DEFAULT_FEED));
    }
}
