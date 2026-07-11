package com.accessguard.identity.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Topics are declared here and created by KafkaAdmin at startup; the broker
 * runs with auto-topic-creation disabled so nothing exists by accident.
 * permission.changed and friends land here in Week 3.
 */
@Configuration
public class KafkaTopicsConfig {

    /**
     * Week 1 scaffolding: proves the produce/consume pipeline end to end
     * before any real event logic is built. Removed when real topics arrive.
     */
    public static final String HELLO_WORLD_TOPIC = "hello.world";

    @Bean
    NewTopic helloWorldTopic() {
        return TopicBuilder.name(HELLO_WORLD_TOPIC)
                .partitions(1)
                .replicas(1)
                .build();
    }
}
