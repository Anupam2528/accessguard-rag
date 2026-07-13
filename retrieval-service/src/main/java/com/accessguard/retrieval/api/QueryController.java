package com.accessguard.retrieval.api;

import com.accessguard.retrieval.api.dto.CitationResponse;
import com.accessguard.retrieval.api.dto.QueryRequest;
import com.accessguard.retrieval.auth.AuthContext;
import com.accessguard.retrieval.auth.PrincipalSetResolver;
import com.accessguard.retrieval.events.QueryAuditPublisher;
import com.accessguard.retrieval.generation.AnswerService;
import com.accessguard.retrieval.generation.GroundedAnswer;
import com.accessguard.retrieval.query.QueryService;
import com.accessguard.retrieval.search.ScoredChunk;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * The full permission-enforced RAG flow: resolve who's asking, retrieve only
 * what they may see, ground generation in exactly that (or refuse to
 * generate at all if nothing was retrieved), and audit every step.
 */
@RestController
class QueryController {

    private final QueryService queryService;
    private final AnswerService answerService;
    private final PrincipalSetResolver principalSetResolver;
    private final QueryAuditPublisher auditPublisher;

    QueryController(QueryService queryService, AnswerService answerService,
                    PrincipalSetResolver principalSetResolver, QueryAuditPublisher auditPublisher) {
        this.queryService = queryService;
        this.answerService = answerService;
        this.principalSetResolver = principalSetResolver;
        this.auditPublisher = auditPublisher;
    }

    @PostMapping("/api/query")
    QueryResponse query(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody QueryRequest request) {
        AuthContext context = AuthContext.from(jwt);
        // Resolved once here for the audit trail; QueryService resolves its
        // own copy internally for the OpenSearch filter - both reads are
        // against the same fresh database state, so they always agree.
        List<UUID> principalSet = principalSetResolver.resolve(context);
        List<ScoredChunk> chunks = queryService.retrieve(context, request.question());
        GroundedAnswer answer = answerService.answer(request.question(), chunks);

        auditPublisher.publish(context, principalSet, request.question(), chunks, !chunks.isEmpty());

        List<CitationResponse> citations = answer.citations().stream()
                .map(CitationResponse::from)
                .toList();
        return new QueryResponse(request.question(), answer.answer(), citations);
    }

    record QueryResponse(String question, String answer, List<CitationResponse> citations) {
    }
}
