package com.accessguard.identity.events;

import com.accessguard.identity.config.KafkaTopicsConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicReference;

@Component
public class HelloWorldConsumer {

    private static final Logger log = LoggerFactory.getLogger(HelloWorldConsumer.class);

    // Holds the most recent payload so the pipeline is observable from tests;
    // real consumers will have real side effects to assert on instead.
    private final AtomicReference<String> lastMessage = new AtomicReference<>();

    @KafkaListener(topics = KafkaTopicsConfig.HELLO_WORLD_TOPIC)
    void onMessage(ConsumerRecord<String, String> record) {
        log.info("Received from {} partition={} offset={} key={} value={}",
                record.topic(), record.partition(), record.offset(), record.key(), record.value());
        lastMessage.set(record.value());
    }

    public String lastMessage() {
        return lastMessage.get();
    }
}
