package com.accessguard.audit.api;

import com.accessguard.audit.api.dto.AuditLogEntryResponse;
import com.accessguard.audit.service.AuditQueryService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/tenants/{tenantId}/audit")
class AuditController {

    private final AuditQueryService queryService;

    AuditController(AuditQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/queries")
    Page<AuditLogEntryResponse> queriesByPrincipal(
            @PathVariable UUID tenantId,
            @RequestParam UUID principalId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queryService.queriesByPrincipal(tenantId, principalId, pageable(page, size))
                .map(AuditLogEntryResponse::from);
    }

    @GetMapping("/permission-changes")
    Page<AuditLogEntryResponse> permissionChangesByDocument(
            @PathVariable UUID tenantId,
            @RequestParam UUID documentId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queryService.permissionHistoryByDocument(tenantId, documentId, pageable(page, size))
                .map(AuditLogEntryResponse::from);
    }

    /**
     * No Sort attached: both repository queries already declare their own
     * ORDER BY created_at DESC (one via the OrderByCreatedAtDesc method-name
     * suffix, the other explicitly in its native SQL). A Pageable carrying a
     * Sort into a native query with its own ORDER BY throws
     * "Cannot use native queries with dynamic sorting".
     */
    private Pageable pageable(int page, int size) {
        return PageRequest.of(page, Math.min(size, 100));
    }
}
