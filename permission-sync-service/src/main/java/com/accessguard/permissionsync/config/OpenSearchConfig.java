package com.accessguard.permissionsync.config;

import org.apache.hc.core5.http.HttpHost;
import org.opensearch.client.json.jackson.JacksonJsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.transport.httpclient5.ApacheHttpClient5TransportBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URISyntaxException;

/**
 * Kept deliberately external-config-driven: the Week 6 cutover to OpenSearch
 * Serverless should be an endpoint (plus auth) change, not a code change.
 */
@Configuration
public class OpenSearchConfig {

    @Bean
    OpenSearchClient openSearchClient(OpenSearchProperties properties) {
        try {
            return new OpenSearchClient(ApacheHttpClient5TransportBuilder
                    .builder(HttpHost.create(properties.endpoint()))
                    .setMapper(new JacksonJsonpMapper())
                    .build());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(
                    "Invalid accessguard.opensearch.endpoint: " + properties.endpoint(), e);
        }
    }
}
