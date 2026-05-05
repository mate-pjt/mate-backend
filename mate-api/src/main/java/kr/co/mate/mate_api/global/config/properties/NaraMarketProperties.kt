package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "mate.api.nara-market")
data class NaraMarketProperties(
    val baseUrl: String,
    val serviceKey: String,
    val pageSize: Int,
)
