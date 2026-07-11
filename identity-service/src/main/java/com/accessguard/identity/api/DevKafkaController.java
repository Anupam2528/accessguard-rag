package com.accessguard.identity.api;

import com.accessguard.identity.events.HelloWorldProducer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Week 1 scaffolding: manual trigger for the Kafka hello-world pipeline.
 * Goes away when the first real event (permission.changed, Week 3) exists.
 */
@RestController
@RequestMapping("/api/dev")
class DevKafkaController {

    record HelloKafkaRequest(@NotBlank String message) {
    }

    private final HelloWorldProducer producer;

    DevKafkaController(HelloWorldProducer producer) {
        this.producer = producer;
    }

    @PostMapping("/hello-kafka")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void send(@Valid @RequestBody HelloKafkaRequest request) {
        producer.send(request.message());
    }
}
