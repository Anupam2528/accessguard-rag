package com.accessguard.identity.events;

import com.accessguard.identity.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Proves the whole pipeline with nothing mocked: HTTP request -> producer ->
 * real Kafka broker -> @KafkaListener consumer.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class KafkaHelloWorldIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private HelloWorldConsumer consumer;

    @Test
    void messagePostedOverHttpIsConsumedFromKafka() {
        String message = "hello-" + UUID.randomUUID();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<Void> response = restTemplate.postForEntity(
                "/api/dev/hello-kafka",
                new HttpEntity<>("{\"message\":\"%s\"}".formatted(message), headers),
                Void.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(
                () -> assertThat(consumer.lastMessage()).isEqualTo(message));
    }

    @Test
    void blankMessageIsRejectedBeforeReachingKafka() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<Void> response = restTemplate.postForEntity(
                "/api/dev/hello-kafka",
                new HttpEntity<>("{\"message\":\"\"}", headers),
                Void.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
