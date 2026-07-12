package com.accessguard.chunking.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "accessguard.opensearch")
public record OpenSearchProperties(String endpoint) {
}
