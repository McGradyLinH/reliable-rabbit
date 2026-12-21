package com.example.rabbit;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final RabbitTemplate rabbit;
    private final MessageStore store;
    private final RedissonClient redisson;

    OutboxPublisher(RabbitTemplate rabbit, MessageStore store, RedissonClient redisson) {
        this.rabbit = rabbit;
        this.store = store;
        this.redisson = redisson;
    }

    @Scheduled(fixedDelay = 1000)
    void dispatch() {
        var lock = redisson.getLock("mq:outbox:dispatch");
        if (!lock.tryLock()) {
            return;
        }
        try {
            sendPendingMessages();
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private void sendPendingMessages() {
        for (var pending : store.pending()) {
            boolean confirmed = false;
            try {
                var correlation = new CorrelationData();
                var message = MessageBuilder.withBody(pending.body().getBytes(StandardCharsets.UTF_8))
                        .setMessageId(pending.id().toString())
                        .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
                rabbit.send(RabbitConfig.EXCHANGE, RabbitConfig.KEY, message, correlation);
                var confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
                confirmed = confirm.isAck() && correlation.getReturned() == null;
                if (!confirmed) {
                    log.warn("Retry {}: confirm={}, returned={}", pending.id(), confirm, correlation.getReturned() != null);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                log.warn("Retry {}: {}", pending.id(), failure.toString());
            }
            store.finishAttempt(pending, confirmed);
        }
    }
}