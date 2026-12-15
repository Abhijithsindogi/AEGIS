package org.aegis;

import java.security.SecureRandom;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/family")
class FamilyApi {
    private final JdbcTemplate db;
    private final FieldApi auth;
    FamilyApi(JdbcTemplate db,FieldApi auth) {this.db=db;this.auth=auth;}

    @PostMapping("/invite")
    @Transactional
    Map<String,String> invite(@RequestHeader("Authorization") String bearer) {
        UUID owner=auth.authenticate(bearer);
        UUID id=db.queryForObject("""
            INSERT INTO family_group(id,owner) VALUES(?,?) ON CONFLICT(owner)
            DO UPDATE SET owner=excluded.owner RETURNING id
            """,UUID.class,UUID.randomUUID(),owner);
        db.update("insert into family_member(account_id,group_id) values(?,?) on conflict do nothing",owner,id);
        if (!id.equals(db.queryForObject("select group_id from family_member where account_id=?",UUID.class,owner)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Leave your existing group first");
        byte[] random=new byte[24]; new SecureRandom().nextBytes(random);
        String code=HexFormat.of().formatHex(random);
        db.update("update family_group set invite_hash=?, invite_expiry=now()+interval '1 hour' where id=?",FieldApi.hash(code),id);
        return Map.of("invite",code);
    }
    record Invite(String invite) {}
    @PostMapping("/join")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void join(@RequestHeader("Authorization") String bearer,@RequestBody Invite input) {
        UUID user=auth.authenticate(bearer);
        if(input.invite()==null || !input.invite().matches("[a-f0-9]{48}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var groups=db.queryForList("""
            UPDATE family_group SET invite_hash=null WHERE invite_hash=? AND invite_expiry>now() RETURNING id
            """,UUID.class,FieldApi.hash(input.invite()));
        if(groups.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if(db.update("insert into family_member(account_id,group_id) values(?,?) on conflict do nothing",user,groups.getFirst())==0)
            throw new ResponseStatusException(HttpStatus.CONFLICT);
    }
    @GetMapping("/checkins")
    List<Map<String,Object>> list(@RequestHeader("Authorization") String bearer) {
        return db.queryForList("""
            SELECT DISTINCT ON(e.owner) e.owner,e.description,e.observed,e.received,ST_X(e.position) lon,ST_Y(e.position) lat
            FROM family_member viewer JOIN family_member member ON member.group_id=viewer.group_id
            JOIN field_event e ON e.owner=member.account_id AND e.kind='checkin' AND e.observed>=member.sharing_since
            WHERE viewer.account_id=? ORDER BY e.owner,e.observed DESC
            """,auth.authenticate(bearer));
    }
    @DeleteMapping
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@RequestHeader("Authorization") String bearer) {
        UUID user=auth.authenticate(bearer);
        db.update("delete from family_member where account_id=?",user);
        db.update("delete from family_group where owner=?",user);
    }
}
