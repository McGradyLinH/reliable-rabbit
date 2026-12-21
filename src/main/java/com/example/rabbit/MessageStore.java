package com.example.rabbit;

import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MessageStore {
    record Pending(UUID id, String body, int attempts) {}
    record Status(UUID id, boolean sent, int attempts, boolean received) {}

    private final JdbcTemplate jdbc;

    public MessageStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public UUID enqueue(String body) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox(id, body) VALUES (?, ?)", id, body);
        return id;
    }

    List<Pending> pending() {
        return jdbc.query("""
                SELECT id, body, attempts FROM outbox WHERE NOT sent AND next_attempt <= CURRENT_TIMESTAMP
                ORDER BY next_attempt LIMIT 20
                """, (row, index) -> new Pending(row.getObject(1, UUID.class), row.getString(2), row.getInt(3)));
    }

    void finishAttempt(Pending message, boolean confirmed) {
        int delay = 1 << Math.min(message.attempts(), 6);
        jdbc.update("""
                UPDATE outbox SET sent = ?, attempts = attempts + 1,
                    next_attempt = DATEADD('SECOND', ?, CURRENT_TIMESTAMP) WHERE id = ? AND NOT sent
                """, confirmed, delay, message.id());
    }

    @Transactional
    public void consume(UUID id, String body) {
        try {
            jdbc.update("INSERT INTO received(id, body) VALUES (?, ?)", id, body);
        } catch (DuplicateKeyException alreadyReceived) {
            return;
        }
    }

    List<Status> status(UUID id) {
        return jdbc.query("""
                SELECT sent, attempts, EXISTS(SELECT 1 FROM received WHERE id = outbox.id)
                FROM outbox WHERE id = ?
                """, (row, index) -> new Status(id, row.getBoolean(1), row.getInt(2), row.getBoolean(3)), id);
    }
}