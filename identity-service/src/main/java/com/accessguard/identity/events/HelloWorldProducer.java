package com.accessguard.identity.events;

import com.accessguard.identity.config.KafkaTopicsConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Component
public class HelloWorldProducer {

    private static final Logger log = LoggerFactory.getLogger(HelloWorldProducer.class);

    private final KafkaTemplate<String, String> kafkaTemplate;

    public HelloWorldProducer(KafkaTemplate<String, String> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public CompletableFuture<SendResult<String, String>> send(String message) {
        String key = UUID.randomUUID().toString();
        return kafkaTemplate.send(KafkaTopicsConfig.HELLO_WORLD_TOPIC, key, message)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        log.error("Failed to publish to {}: {}", KafkaTopicsConfig.HELLO_WORLD_TOPIC, message, failure);
                    } else {
                        log.info("Published to {} partition={} offset={} key={}",
                                KafkaTopicsConfig.HELLO_WORLD_TOPIC,
                                result.getRecordMetadata().partition(),
                                result.getRecordMetadata().offset(),
                                key);
                    }
                });
    }
}
