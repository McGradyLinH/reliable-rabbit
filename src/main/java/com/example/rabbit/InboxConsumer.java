package com.example.rabbit;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
class InboxConsumer {
    private static final Logger log = LoggerFactory.getLogger(InboxConsumer.class);
    private final MessageStore store;

    InboxConsumer(MessageStore store) {
        this.store = store;
    }

    @RabbitListener(queues = RabbitConfig.QUEUE)
    void receive(Message message, Channel channel) throws IOException {
        var properties = message.getMessageProperties();
        long tag = properties.getDeliveryTag();
        try {
            store.consume(UUID.fromString(properties.getMessageId()), new String(message.getBody(), StandardCharsets.UTF_8));
        } catch (RuntimeException failure) {
            log.warn("Consumption failed for {}", properties.getMessageId(), failure);
            channel.basicReject(tag, true);
            return;
        }
        channel.basicAck(tag, false);
    }
}