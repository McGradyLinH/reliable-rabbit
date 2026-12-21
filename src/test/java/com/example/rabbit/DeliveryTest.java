package com.example.rabbit;

import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.redisson.api.RedissonClient;
import org.redisson.api.RLock;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import static org.mockito.Mockito.*;

class DeliveryTest {
    private final MessageStore store = mock(MessageStore.class);
    private final UUID id = UUID.randomUUID();
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final RedissonClient redisson = mock(RedissonClient.class);
    private final RLock lock = mock(RLock.class);
    private final OutboxPublisher publisher = new OutboxPublisher(rabbit, store, redisson);

    @BeforeEach
    void setupLock() {
        when(redisson.getLock("mq:outbox:dispatch")).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
    }

    @Test
    void busyLockSkipsScan() {
        when(lock.tryLock()).thenReturn(false);
        publisher.dispatch();
        verifyNoInteractions(store, rabbit);
        verify(lock, never()).unlock();
    }

    @Test
    void failedScanReleasesLock() {
        when(store.pending()).thenThrow(new IllegalStateException("database unavailable"));
        assertThrows(IllegalStateException.class, publisher::dispatch);
        verify(lock).unlock();
    }

    @ParameterizedTest
    @CsvSource({"true,false,true", "true,true,false", "false,false,false"})
    void onlyRoutedAckMarksSent(boolean ack, boolean returned, boolean sent) {
        var pending = new MessageStore.Pending(id, "hello", 0);
        when(store.pending()).thenReturn(List.of(pending));
        doAnswer(call -> {
            CorrelationData data = call.getArgument(3);
            if (returned) {
                data.setReturned(new ReturnedMessage(call.getArgument(2), 312, "NO_ROUTE", RabbitConfig.EXCHANGE, RabbitConfig.KEY));
            }
            data.getFuture().complete(new CorrelationData.Confirm(ack, null));
            return null;
        }).when(rabbit).send(eq(RabbitConfig.EXCHANGE), eq(RabbitConfig.KEY), any(Message.class), any(CorrelationData.class));
        publisher.dispatch();
        verify(lock).unlock();
        verify(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        verify(store).finishAttempt(pending, sent);
    }

    @Test
    void failureRequeuesAndOnlySuccessfulRetryIsAcknowledged() throws IOException {
        var channel = mock(Channel.class);
        var consumer = new InboxConsumer(store);
        var message = MessageBuilder.withBody(new byte[0]).setMessageId(id.toString()).build();
        doThrow(new IllegalStateException("rollback")).doNothing().when(store).consume(id, "");
        message.getMessageProperties().setDeliveryTag(1);
        consumer.receive(message, channel);
        verify(channel).basicReject(1, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        message.getMessageProperties().setDeliveryTag(2);
        consumer.receive(message, channel);
        var order = inOrder(store, channel);
        order.verify(channel).basicReject(1, true);
        order.verify(store).consume(id, "");
        order.verify(channel).basicAck(2, false);
    }
}