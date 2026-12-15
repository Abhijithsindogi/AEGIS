package org.aegis;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FieldService {
    public static void main(String[] args) { SpringApplication.run(FieldService.class, args); }
}

@RestController
@RequestMapping("/v1")
class FieldApi {
    private final JdbcTemplate db;
    private final SecureRandom random = new SecureRandom();
    FieldApi(JdbcTemplate db) { this.db = db; }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    UUID authenticate(String header) {
        if (header == null || !header.matches("Bearer [a-f0-9]{64}"))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return db.queryForList("select id from account where token_hash=?", UUID.class, hash(header.substring(7)))
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
    @PostMapping("/devices")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,String> register() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        db.update("insert into account(id,token_hash) values(?,?)", UUID.randomUUID(), hash(token));
        return Map.of("token", token);
    }
    record Event(@NotNull @Pattern(regexp="assistance|report|checkin") String kind,
                 @NotBlank @Size(max=1600) String description, @NotNull Instant observed,
                 @DecimalMin("-90") @DecimalMax("90") Double lat, @DecimalMin("-180") @DecimalMax("180") Double lon) {}

    @PutMapping("/events/{id}")
    @Transactional
    Map<String,String> receive(@RequestHeader(value="Authorization",required=false) String header,
                               @PathVariable UUID id, @Valid @RequestBody Event event) {
        UUID owner = authenticate(header);
        if ((event.lat() == null) != (event.lon() == null) || event.observed().isAfter(Instant.now().plusSeconds(300)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String shape = event.lat() == null ? null : "POINT("+event.lon()+" "+event.lat()+")";
        db.update("""
            INSERT INTO field_event(owner,id,kind,description,observed,position)
            VALUES(?,?,?,?,?,ST_GeomFromText(?,4326)) ON CONFLICT(owner,id) DO NOTHING
            """, owner,id,event.kind(),event.description(),Timestamp.from(event.observed()),shape);
        Boolean same = db.queryForObject("""
            SELECT kind=? AND description=? AND observed=? AND
            ST_AsBinary(position) IS NOT DISTINCT FROM ST_AsBinary(ST_GeomFromText(?,4326))
            FROM field_event WHERE owner=? AND id=?
            """, Boolean.class,event.kind(),event.description(),Timestamp.from(event.observed()),shape,owner,id);
        if (!Boolean.TRUE.equals(same)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return Map.of("id",id.toString(),"state","stored_by_server");
    }
    @GetMapping("/events/{id}")
    Map<String,Object> event(@RequestHeader(value="Authorization",required=false) String header,@PathVariable UUID id) {
        UUID owner = authenticate(header);
        var rows = db.queryForList("""
            select id,kind,observed,received,verification,assistance_state from field_event
            where owner=? and id=?
            """, owner, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return Map.of("event", rows.getFirst(), "checked", Instant.now().toString());
    }
    @GetMapping("/sync")
    Map<String,Object> sync(@RequestHeader(value="Authorization",required=false) String header) {
        UUID owner = authenticate(header);
        var rows = db.queryForList("""
            select kind, count(*) total, max(received) latest from field_event where owner=? group by kind
            """, owner);
        return Map.of("owner", owner.toString(), "events", rows, "checked", Instant.now().toString());
    }
    @DeleteMapping("/device")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@RequestHeader(value="Authorization",required=false) String header) {
        db.update("delete from account where id=?",authenticate(header));
    }
}
