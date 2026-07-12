package com.accessguard.permissionsync.sync;

import com.accessguard.permissionsync.acl.AclSnapshot;
import com.accessguard.permissionsync.config.OpenSearchProperties;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch.core.UpdateByQueryResponse;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * One update_by_query per sync: OpenSearch rewrites the two ACL arrays on
 * every chunk of the document server-side - no per-chunk round trips, and
 * the embeddings themselves are never touched.
 */
@Component
public class ChunkAclUpdater {

    private final OpenSearchClient client;
    private final OpenSearchProperties properties;

    public ChunkAclUpdater(OpenSearchClient client, OpenSearchProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    public long applySnapshot(UUID documentId, AclSnapshot snapshot) {
        try {
            UpdateByQueryResponse response = client.updateByQuery(u -> u
                    .index(properties.index())
                    .query(q -> q.term(t -> t
                            .field("document_id")
                            .value(FieldValue.of(documentId.toString()))))
                    .script(s -> s.inline(i -> i
                            .lang("painless")
                            .source("ctx._source.allowed_principal_ids = params.allowed;"
                                    + " ctx._source.denied_principal_ids = params.denied")
                            .params(Map.of(
                                    "allowed", JsonData.of(snapshot.allowedPrincipalIds()),
                                    "denied", JsonData.of(snapshot.deniedPrincipalIds())))))
                    .refresh(true));
            return response.updated() != null ? response.updated() : 0L;
        } catch (Exception e) {
            throw new SyncFailureException(
                    "OpenSearch ACL update failed for document %s: %s".formatted(documentId, e.getMessage()), e);
        }
    }
}
