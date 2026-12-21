package com.example.rabbit;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@Import(MessageStore.class)
class MessageStoreTest {
    @Autowired MessageStore store;
    @Autowired JdbcTemplate jdbc;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentDeliveriesCommitOnlyOneRecord() throws Exception {
        var id = UUID.randomUUID();
        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                store.consume(id, "first");
                return null;
            });
            var second = workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                store.consume(id, "second");
                return null;
            });
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
            assertThat(jdbc.queryForObject("SELECT body FROM received WHERE id = ?", String.class, id))
                    .isIn("first", "second");
        } finally {
            jdbc.update("DELETE FROM received WHERE id = ?", id);
        }
    }

    @Test
    void retryKeepsOriginalIdAndRedeliveryDoesNotRepeatBusinessWrite() {
        var id = store.enqueue("first");
        store.finishAttempt(store.pending().getFirst(), false);
        assertThat(store.pending()).isEmpty();
        jdbc.update("UPDATE outbox SET next_attempt = CURRENT_TIMESTAMP");
        var retry = store.pending().getFirst();
        assertThat(retry.id()).isEqualTo(id);
        store.finishAttempt(retry, true);
        store.consume(id, "first");
        store.consume(id, "duplicate");
        assertThat(jdbc.queryForObject("SELECT body FROM received", String.class)).isEqualTo("first");
        assertThat(store.status(id)).containsExactly(new MessageStore.Status(id, true, 2, true));
    }
}