package org.aegis;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class AccountIntegrationTest {
    @Test void provisionAuthenticateAndRevoke() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:identity;DB_CLOSE_DELAY=-1"));
        jdbc.execute("create table account(id uuid primary key, token_hash char(64) unique)");
        var api = new FieldApi(jdbc);
        var token = api.register().get("token");
        assertNotEquals(token, jdbc.queryForObject("select token_hash from account",String.class));
        assertNotNull(api.authenticate("Bearer "+token));
        assertThrows(ResponseStatusException.class, ()->api.authenticate(null));
        api.delete("Bearer "+token);
        assertThrows(ResponseStatusException.class, ()->api.authenticate("Bearer "+token));
    }
}
