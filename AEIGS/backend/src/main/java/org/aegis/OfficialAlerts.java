package org.aegis;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;

/**
 * Official CAP alert ingestion. Only the documented NDMA SACHET public index is
 * accepted, every referenced document must be an HTTPS url on that host, and no
 * alert is invented when the authority is unreachable.
 */
@Service
class AlertIngestor {
    private static final Logger log = LoggerFactory.getLogger(AlertIngestor.class);
    static final String DEFAULT_FEED = "https://sachet.ndma.gov.in/cap_public_website/rss/rss_karnataka.xml";
    private static final Pattern CAP_LINK = Pattern.compile("https://sachet\\.ndma\\.gov\\.in/cap_public_website/FetchXMLFile\\?identifier=[0-9]+");
    private static final int FEED_LIMIT = 800_000;
    private static final int DOCUMENT_LIMIT = 1_500_000;
    private final JdbcTemplate db;
    private final String feed;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).build();

    AlertIngestor(JdbcTemplate db, @Value("${aegis.alerts.feed:" + DEFAULT_FEED + "}") String feed) {
        this.db = db;
        this.feed = feed;
        requireAllowed(feed);
    }

    static void requireAllowed(String url) {
        URI uri;
        try { uri = URI.create(url); } catch (IllegalArgumentException e) { throw new IllegalArgumentException("Invalid alert feed URL"); }
        if (!"https".equals(uri.getScheme()) || !"sachet.ndma.gov.in".equals(uri.getHost()) || uri.getUserInfo() != null)
            throw new IllegalArgumentException("Alert feed must be the documented HTTPS NDMA SACHET host");
    }

    record Result(int stored, int seen, String detail) {}

    synchronized Result ingest() {
        long run = db.queryForObject("insert into alert_ingest_run(detail) values('started') returning id", Long.class);
        try {
            byte[] index = get(feed, FEED_LIMIT);
            String html = new String(index, StandardCharsets.UTF_8);
            Set<String> links = new LinkedHashSet<>();
            CAP_LINK.matcher(html).results().limit(20).forEach(m -> links.add(m.group()));
            int stored = 0;
            for (String link : links) {
                requireAllowed(link);
                byte[] document = get(link, DOCUMENT_LIMIT);
                CapParser.Alert alert = CapParser.parse(document, link);
                if (alert == null) continue;
                stored += db.update("""
                    INSERT INTO official_alert(alert_id,source_url,sender,sent,msg_type,event,severity,urgency,
                      certainty,area_desc,effective,onset,expires,instructions,ingested)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,now())
                    ON CONFLICT(alert_id) DO UPDATE SET source_url=excluded.source_url,sender=excluded.sender,
                      sent=excluded.sent,msg_type=excluded.msg_type,event=excluded.event,severity=excluded.severity,
                      urgency=excluded.urgency,certainty=excluded.certainty,area_desc=excluded.area_desc,
                      effective=excluded.effective,onset=excluded.onset,expires=excluded.expires,
                      instructions=excluded.instructions,ingested=now()
                    """, alert.id(), alert.source(), alert.sender(), ts(alert.sent()), alert.msgType(),
                    alert.event(), alert.severity(), alert.urgency(), alert.certainty(), alert.area(),
                    ts(alert.effective()), ts(alert.onset()), ts(alert.expires()), alert.instructions());
            }
            String detail = "seen=" + links.size() + ",stored=" + stored;
            db.update("update alert_ingest_run set finished=now(),ok=true,detail=? where id=?", detail, run);
            return new Result(stored, links.size(), detail);
        } catch (Exception e) {
            log.warn("Official alert ingestion failed", e);
            String detail = "failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            detail = detail.replaceAll("[\\r\\n]", " ");
            if (detail.length() > 240) detail = detail.substring(0, 240);
            db.update("update alert_ingest_run set finished=now(),ok=false,detail=? where id=?", detail, run);
            return new Result(0, 0, detail);
        }
    }

    private byte[] get(String url, int limit) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25))
            .header("User-Agent", "AEGIS/0.1 official-alert-ingestion").GET().build();
        HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IllegalStateException("HTTP " + response.statusCode());
        byte[] body = response.body();
        if (body.length > limit) throw new IllegalStateException("Document exceeds size limit");
        return body;
    }

    private static Timestamp ts(Instant instant) { return instant == null ? null : Timestamp.from(instant); }

    @ConditionalOnProperty(name = "aegis.alerts.enabled", havingValue = "true")
    @Service
    static class Scheduler {
        private final AlertIngestor ingestor;
        Scheduler(AlertIngestor ingestor) { this.ingestor = ingestor; }
        @Scheduled(fixedDelayString = "${aegis.alerts.interval:3600000}", initialDelayString = "60000")
        void refresh() { ingestor.ingest(); }
    }
}

final class CapParser {
    private CapParser() {}

    record Alert(String id, String source, String sender, Instant sent, String msgType, String event,
                 String severity, String urgency, String certainty, String area, Instant effective,
                 Instant onset, Instant expires, String instructions) {}

    static Alert parse(byte[] xml, String source) throws Exception {
        if (xml == null || xml.length == 0 || xml.length > 1_500_000)
            throw new IllegalArgumentException("Invalid CAP document size");
        String prefix = new String(xml, 0, Math.min(xml.length, 4096), StandardCharsets.UTF_8).toUpperCase(Locale.ROOT);
        if (prefix.contains("<!DOCTYPE") || prefix.contains("<!ENTITY"))
            throw new IllegalArgumentException("DTD is not permitted");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        Element root = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml)).getDocumentElement();
        if (!"urn:oasis:names:tc:emergency:cap:1.2".equals(root.getNamespaceURI()) || !"alert".equals(root.getLocalName()))
            throw new IllegalArgumentException("Not a CAP 1.2 alert document");
        if (!"Actual".equals(text(root, "status")) || !"Public".equals(text(root, "scope"))) return null;
        Element info = (Element) root.getElementsByTagNameNS("urn:oasis:names:tc:emergency:cap:1.2", "info").item(0);
        String id = text(root, "identifier");
        String sender = text(root, "sender");
        Instant sent = instant(text(root, "sent"));
        String event = info == null ? "" : text(info, "event");
        if (id.isBlank() || sender.isBlank() || sent == null || event.isBlank())
            throw new IllegalArgumentException("CAP alert is missing identifier, sender, sent or event");
        String msgType = text(root, "msgType");
        return new Alert(id, source, sender, sent, msgType.isBlank() ? "Alert" : msgType, event,
            value(info, "severity", "Unknown"), value(info, "urgency", "Unknown"), value(info, "certainty", "Unknown"),
            value(info, "areaDesc", ""), info == null ? null : instant(text(info, "effective")),
            info == null ? null : instant(text(info, "onset")), info == null ? null : instant(text(info, "expires")),
            value(info, "instruction", ""));
    }

    private static String value(Element info, String tag, String fallback) {
        if (info == null) return fallback;
        String v = text(info, tag);
        return v.isBlank() ? fallback : v;
    }
    private static String text(Element element, String tag) {
        var nodes = element.getElementsByTagNameNS("urn:oasis:names:tc:emergency:cap:1.2", tag);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent().trim();
    }
    private static Instant instant(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Instant.parse(value); }
        catch (java.time.format.DateTimeParseException e) { return java.time.OffsetDateTime.parse(value).toInstant(); }
    }
}

@RestController
class AlertsApi {
    private final JdbcTemplate db;
    private final AlertIngestor ingestor;
    private final OperationsApi operations;
    AlertsApi(JdbcTemplate db, AlertIngestor ingestor, OperationsApi operations) {
        this.db = db; this.ingestor = ingestor; this.operations = operations;
    }

    @GetMapping("/v1/alerts")
    Map<String, Object> alerts(@RequestParam(defaultValue = "false") boolean active) {
        String where = active ? "where expires is null or expires > now()" : "";
        return Map.of("checked", Instant.now().toString(),
            "alerts", db.queryForList("select * from official_alert " + where + " order by sent desc limit 100"));
    }

    @GetMapping("/v1/alerts/status")
    Map<String, Object> status() {
        List<Map<String, Object>> runs = db.queryForList("select * from alert_ingest_run order by id desc limit 5");
        return Map.of("runs", runs, "configured", "NDMA SACHET Karnataka public CAP index");
    }

    @PostMapping("/v1/operations/alerts/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, Object> refresh(@RequestHeader("Authorization") String token) {
        operations.operator(token);
        // Completes synchronously so the operator receives an honest result; the
        // mobile client is never blocked by ingestion.
        var result = ingestor.ingest();
        return Map.of("seen", result.seen(), "stored", result.stored(), "detail", result.detail());
    }
}
