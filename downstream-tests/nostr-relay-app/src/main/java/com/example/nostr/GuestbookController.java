package com.example.nostr;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
class GuestbookController {
    private final JdbcTemplate jdbc;

    GuestbookController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/guestbook")
    List<String> messages() {
        return jdbc.queryForList("SELECT message FROM guestbook ORDER BY id", String.class);
    }

    @PostMapping("/guestbook")
    void sign(@RequestBody String message) {
        jdbc.update("INSERT INTO guestbook (message) VALUES (?)", message);
    }
}
