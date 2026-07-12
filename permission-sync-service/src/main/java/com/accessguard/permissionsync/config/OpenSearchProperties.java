package com.accessguard.permissionsync.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "accessguard.opensearch")
public record OpenSearchProperties(
        String endpoint,
        @DefaultValue("document-chunks") String index) {
}
