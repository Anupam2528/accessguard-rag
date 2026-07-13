package com.accessguard.retrieval.api;

import com.accessguard.retrieval.api.dto.QueryRequest;
import com.accessguard.retrieval.api.dto.RetrievedChunkResponse;
import com.accessguard.retrieval.auth.AuthContext;
import com.accessguard.retrieval.query.QueryService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Step B shape: returns the raw ACL-filtered retrieval result so enforcement
 * is verifiable chunk-by-chunk. Step C layers grounded generation with
 * citations on top of this same retrieval.
 */
@RestController
class QueryController {

    private final QueryService queryService;

    QueryController(QueryService queryService) {
        this.queryService = queryService;
    }

    @PostMapping("/api/query")
    QueryResponse query(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody QueryRequest request) {
        AuthContext context = AuthContext.from(jwt);
        List<RetrievedChunkResponse> chunks = queryService.retrieve(context, request.question()).stream()
                .map(RetrievedChunkResponse::from)
                .toList();
        return new QueryResponse(request.question(), chunks);
    }

    record QueryResponse(String question, List<RetrievedChunkResponse> retrievedChunks) {
    }
}
