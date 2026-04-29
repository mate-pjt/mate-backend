package kr.co.mate.mate_api.global.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "mate.api.nara-market")
public record NaraMarketProperties(
        String baseUrl,
        String serviceKey,
        int pageSize
) {
}
