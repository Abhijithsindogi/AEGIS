package org.aegis;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Non-sensitive, optional cross-device settings. Emergency profiles are never uploaded. */
@RestController
@RequestMapping("/v1/preferences")
class PreferencesApi {
    private final JdbcTemplate db;
    private final FieldApi auth;
    PreferencesApi(JdbcTemplate db, FieldApi auth) { this.db = db; this.auth = auth; }

    record Prefs(@NotBlank @Pattern(regexp = "en|kn|hi") String locale,
                 @Min(10) @Max(15) int radiusKm,
                 @Min(2) @Max(3) int movementKm,
                 boolean wifiOnly, boolean autoCache) {}

    @GetMapping
    Map<String, Object> get(@RequestHeader(value = "Authorization", required = false) String token) {
        UUID owner = auth.authenticate(token);
        var rows = db.queryForList("select locale,radius_km,movement_km,wifi_only,auto_cache,updated from device_preference where owner=?", owner);
        return Map.of("preferences", rows.isEmpty()
            ? Map.of("locale", "en", "radiusKm", 15, "movementKm", 3, "wifiOnly", true, "autoCache", true, "default", true)
            : rows.getFirst(), "checked", Instant.now().toString());
    }

    @PutMapping
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void put(@RequestHeader(value = "Authorization", required = false) String token, @Valid @RequestBody Prefs p) {
        UUID owner = auth.authenticate(token);
        db.update("""
            INSERT INTO device_preference(owner,locale,radius_km,movement_km,wifi_only,auto_cache,updated)
            VALUES(?,?,?,?,?,?,now())
            ON CONFLICT(owner) DO UPDATE SET locale=excluded.locale,radius_km=excluded.radius_km,
              movement_km=excluded.movement_km,wifi_only=excluded.wifi_only,auto_cache=excluded.auto_cache,updated=now()
            """, owner, p.locale(), p.radiusKm(), p.movementKm(), p.wifiOnly(), p.autoCache());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@RequestHeader(value = "Authorization", required = false) String token) {
        db.update("delete from device_preference where owner=?", auth.authenticate(token));
    }
}
