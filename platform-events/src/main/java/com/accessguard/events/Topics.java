package com.accessguard.events;

/**
 * Kafka topic names shared by producers and consumers. Each topic is declared
 * as a NewTopic bean by its producing service (brokers run with auto-creation
 * disabled), keyed as specified in the plan doc's topic table.
 */
public final class Topics {

    /** Produced by ingestion-service, consumed by chunking-embedding-service. Key: document id. */
    public static final String DOCUMENT_UPLOADED = "document.uploaded";

    /** Produced by chunking-embedding-service. Key: document id. No consumer yet (future notification service). */
    public static final String DOCUMENT_EMBEDDED = "document.embedded";

    private Topics() {
    }
}
