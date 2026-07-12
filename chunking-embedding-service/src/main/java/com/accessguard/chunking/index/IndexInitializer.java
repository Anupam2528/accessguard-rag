package com.accessguard.chunking.index;

import org.opensearch.client.opensearch.OpenSearchClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * Creates the document-chunks index with the k-NN mapping from the plan doc
 * §2: embedding as a 1024-dimension HNSW knn_vector (matching Titan
 * Embeddings v2), ACL fields as keyword arrays for exact-match filtering,
 * tenant_id as keyword because it is the hard filter boundary.
 *
 * InitializingBean rather than ApplicationRunner: bean initialization
 * completes before Kafka listener containers start, so no event can be
 * processed against a missing index. Idempotent across restarts.
 */
@Component
public class IndexInitializer implements InitializingBean {

    public static final String INDEX_NAME = "document-chunks";

    /** Titan Embeddings v2 default output dimension. */
    public static final int EMBEDDING_DIMENSION = 1024;

    private static final Logger log = LoggerFactory.getLogger(IndexInitializer.class);

    private final OpenSearchClient client;

    public IndexInitializer(OpenSearchClient client) {
        this.client = client;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        if (client.indices().exists(b -> b.index(INDEX_NAME)).value()) {
            log.info("Index {} already exists", INDEX_NAME);
            return;
        }
        client.indices().create(c -> c
                .index(INDEX_NAME)
                .settings(s -> s.knn(true))
                .mappings(m -> m
                        .properties("chunk_id", p -> p.keyword(k -> k))
                        .properties("document_id", p -> p.keyword(k -> k))
                        .properties("tenant_id", p -> p.keyword(k -> k))
                        .properties("text", p -> p.text(t -> t))
                        .properties("embedding", p -> p.knnVector(k -> k
                                .dimension(EMBEDDING_DIMENSION)
                                .method(method -> method
                                        .name("hnsw")
                                        // Titan v2 vectors are normalized; cosine
                                        // similarity is supported by the lucene engine
                                        // (nmslib is deprecated, faiss lacks cosinesimil).
                                        .spaceType("cosinesimil")
                                        .engine("lucene"))))
                        .properties("allowed_principal_ids", p -> p.keyword(k -> k))
                        .properties("denied_principal_ids", p -> p.keyword(k -> k))
                        .properties("source_doc_title", p -> p.text(t -> t))
                        .properties("chunk_index", p -> p.integer(i -> i))));
        log.info("Created index {} with k-NN mapping", INDEX_NAME);
    }
}
