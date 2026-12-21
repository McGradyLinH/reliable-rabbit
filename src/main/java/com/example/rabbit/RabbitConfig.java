package com.example.rabbit;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
class RabbitConfig {
    static final String EXCHANGE = "demo.events";
    static final String QUEUE = "demo.inbox";
    static final String KEY = "message.created";

    @Bean
    Declarables topology() {
        var exchange = new DirectExchange(EXCHANGE, true, false);
        var dead = QueueBuilder.durable("demo.dead").quorum().build();
        var inbox = QueueBuilder.durable(QUEUE).quorum()
                .withArgument("x-delivery-limit", 4)
                .withArgument("x-dead-letter-strategy", "at-least-once")
                .withArgument("x-overflow", "reject-publish")
                .deadLetterExchange(EXCHANGE).deadLetterRoutingKey("dead").build();
        return new Declarables(exchange, dead, inbox,
                BindingBuilder.bind(dead).to(exchange).with("dead"),
                BindingBuilder.bind(inbox).to(exchange).with(KEY));
    }
}