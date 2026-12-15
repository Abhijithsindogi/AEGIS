package org.aegis;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class OperationsApi {
    private final JdbcTemplate db;
    private final String operator;
    OperationsApi(JdbcTemplate db,@Value("${OPERATOR_TOKEN:}") String operator) {this.db=db;this.operator=operator;}
    void operator(String supplied) {
        if(operator.length()<32 || !MessageDigest.isEqual(("Bearer "+operator).getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    record Status(@Pattern(regexp="open|closed|unknown") @NotNull String status,
                  @NotBlank @Size(max=240) String source,@NotNull @Future Instant expires) {}
    @PutMapping("/v1/operations/facilities/{node}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void status(@RequestHeader("Authorization") String token,@PathVariable long node,@RequestBody @Valid Status data) {
        operator(token);
        if(node<=0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        db.update("""
            INSERT INTO facility_status(osm_node,status,source,expires) VALUES(?,?,?,?)
            ON CONFLICT(osm_node) DO UPDATE SET status=excluded.status,source=excluded.source,expires=excluded.expires,verified=now()
            """,node,data.status(),data.source(),Timestamp.from(data.expires()));
        db.update("insert into moderation_audit(action,target) values('update facility',?)",Long.toString(node));
    }
    @GetMapping("/v1/facilities/{node}/status")
    List<Map<String,Object>> current(@PathVariable long node) {
        return db.queryForList("select status,source,verified,expires from facility_status where osm_node=? and expires>now()",node);
    }
    record Road(@NotNull Boolean verifiedClosed,@NotNull @DecimalMin("0") @DecimalMax("1") Double exposure,
                @NotNull @DecimalMin("0") @DecimalMax("1") Double uncertainty,
                @NotBlank @Size(max=240) String source,@PastOrPresent @NotNull Instant observed,@Future @NotNull Instant expires) {}
    @PutMapping("/v1/operations/roads/{way}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void road(@RequestHeader("Authorization") String token,@PathVariable long way,@Valid @RequestBody Road road) {
        operator(token);
        if(way<=0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int updated=db.update("""
            INSERT INTO road_observation VALUES(?,?,?,?,?,?,?) ON CONFLICT(osm_way) DO UPDATE SET
            verified_closed=excluded.verified_closed,exposure=excluded.exposure,uncertainty=excluded.uncertainty,
            source=excluded.source,observed=excluded.observed,expires=excluded.expires
            WHERE road_observation.observed<=excluded.observed
            """,way,road.verifiedClosed(),road.exposure(),road.uncertainty(),road.source(),Timestamp.from(road.observed()),Timestamp.from(road.expires()));
        if(updated==0) throw new ResponseStatusException(HttpStatus.CONFLICT);
        db.update("insert into moderation_audit(action,target) values('verify road',?)",String.valueOf(way));
    }
    @GetMapping("/v1/roads")
    Map<String,Object> roads() {
        return Map.of("observations",db.queryForList("select * from road_observation where expires>now() order by osm_way"),
                "checked",Instant.now().toString());
    }
    @GetMapping("/v1/operations/reports")
    List<Map<String,Object>> queue(@RequestHeader("Authorization") String token) {
        operator(token);
        return db.queryForList("""
            select id,owner,description,observed,ST_Y(position) lat,ST_X(position) lon,verification
            from field_event where kind='report' and verification='unverified'
            and observed>now()-interval '24 hours' order by received limit 100
            """);
    }
    record Review(@NotNull @Pattern(regexp="verified|rejected|duplicate") String decision) {}
    record Resource(@NotBlank @Size(max=160) String name,
                    @NotNull @Pattern(regexp="hospital|clinic|police|fire_station|shelter|government_office|pharmacy|relief_centre") String category,
                    @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                    @NotNull @DecimalMin("-180") @DecimalMax("180") Double lon,
                    @NotNull @Size(max=64) String phone,@NotBlank @Size(max=240) String source,
                    @NotNull @Pattern(regexp="open|closed|unknown") String status,@NotNull @Future Instant expires) {}
    @PutMapping("/v1/operations/resources/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resource(@RequestHeader("Authorization") String token,@PathVariable UUID id,@Valid @RequestBody Resource r) {
        operator(token);
        db.update("""
            INSERT INTO resource(id,name,category,position,phone,source,status,expires)
            VALUES(?,?,?,ST_SetSRID(ST_MakePoint(?,?),4326)::geography,?,?,?,?)
            ON CONFLICT(id) DO UPDATE SET name=excluded.name,category=excluded.category,position=excluded.position,
            phone=excluded.phone,source=excluded.source,status=excluded.status,verified=now(),expires=excluded.expires
            """,id,r.name(),r.category(),r.lon(),r.lat(),r.phone(),r.source(),r.status(),Timestamp.from(r.expires()));
        db.update("insert into moderation_audit(action,target) values('verify resource',?)",id.toString());
    }
    @GetMapping("/v1/resources")
    Map<String,Object> nearby(@RequestParam double lat,@RequestParam double lon,
                              @RequestParam(required=false) String category) {
        if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if(category!=null && !category.matches("hospital|clinic|police|fire_station|shelter|government_office|pharmacy|relief_centre"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Unknown resource category");
        String filter = category==null ? "" : "AND category=?";
        Object[] args = category==null ? new Object[]{lon,lat,lon,lat,lon,lat}
            : new Object[]{lon,lat,lon,lat,category,lon,lat};
        return Map.of("checked",Instant.now().toString(),"resources",db.queryForList("""
            SELECT id,name,category,ST_Y(position::geometry) lat,ST_X(position::geometry) lon,
            phone,source,status,verified,expires,
            ST_Distance(position, ST_SetSRID(ST_MakePoint(?,?),4326)::geography)::double precision AS distance_metres
            FROM resource
            WHERE expires>now() AND ST_DWithin(position, ST_SetSRID(ST_MakePoint(?,?),4326)::geography,18000)
            """+filter+"""
            ORDER BY position <-> ST_SetSRID(ST_MakePoint(?,?),4326)::geography LIMIT 500
            """,args));
    }
    record Assistance(@NotNull @Pattern(regexp="acknowledged|completed") String state) {}
    @PutMapping("/v1/operations/assistance/{owner}/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assistance(@RequestHeader("Authorization") String token,@PathVariable UUID owner,@PathVariable UUID id,
                    @Valid @RequestBody Assistance input) {
        operator(token);
        int rows=db.update("update field_event set assistance_state=? where owner=? and id=? and kind='assistance'",
            input.state(),owner,id);
        if(rows==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        db.update("insert into moderation_audit(action,target) values(?,?)","assistance "+input.state(),id.toString());
    }
    @PutMapping("/v1/operations/reports/{owner}/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void review(@RequestHeader("Authorization") String token,@PathVariable UUID owner,@PathVariable UUID id,
                @Valid @RequestBody Review review) {
        operator(token);
        int rows=db.update("""
            update field_event set verification=? where owner=? and id=? and kind='report'
            and observed>now()-interval '24 hours'
            """,review.decision(),owner,id);
        if(rows==0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        db.update("insert into moderation_audit(action,target) values(?,?)","report "+review.decision(),id.toString());
    }
}
