package com.accessguard.retrieval;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real Postgres and Kafka, same versions as docker-compose. The runner mirrors
 * identity-service's Flyway schema (kept in sync with its migrations) - what
 * the identity service provides in the real stack.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgresContainer() {
        return new PostgreSQLContainer<>("postgres:16-alpine");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafkaContainer() {
        return new KafkaContainer("apache/kafka:3.9.1");
    }

    @Bean
    ApplicationRunner identitySchemaInitializer(JdbcTemplate jdbcTemplate) {
        return args -> {
            jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS identity");
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.tenants (
                        id         uuid PRIMARY KEY,
                        name       text        NOT NULL,
                        created_at timestamptz NOT NULL
                    )
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.principals (
                        id           uuid PRIMARY KEY,
                        tenant_id    uuid NOT NULL REFERENCES identity.tenants (id),
                        type         text NOT NULL CHECK (type IN ('USER', 'GROUP')),
                        external_id  text NOT NULL,
                        display_name text NOT NULL
                    )
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS identity.group_memberships (
                        group_id  uuid NOT NULL REFERENCES identity.principals (id) ON DELETE CASCADE,
                        member_id uuid NOT NULL REFERENCES identity.principals (id) ON DELETE CASCADE,
                        PRIMARY KEY (group_id, member_id)
                    )
                    """);
        };
    }
}
