package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.CompanyProfileEnrichmentWorkerProperties
import kr.co.mate.mate_api.global.config.properties.PublicProcurementStatisticsProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient

/** 통계 전용 base URL과 timeout을 격리하고 한 period 예산이 step lease보다 짧음을 시작 시 검증한다. */
@Configuration
class PublicProcurementStatisticsHttpConfiguration(
    properties: PublicProcurementStatisticsProperties,
    workerProperties: CompanyProfileEnrichmentWorkerProperties,
) {
    init {
        require(properties.maximumPeriodCallDuration() < workerProperties.leaseDuration) {
            "공공조달통계 한 기간 HTTP 예산은 enrichment step lease보다 짧아야 합니다."
        }
    }

    @Bean
    @Qualifier("publicProcurementStatisticsRestClient")
    fun publicProcurementStatisticsRestClient(properties: PublicProcurementStatisticsProperties): RestClient {
        val requestFactory =
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(properties.connectTimeout)
                setReadTimeout(properties.readTimeout)
            }
        return RestClient
            .builder()
            .baseUrl(properties.baseUrl.toASCIIString().trimEnd('/'))
            .requestFactory(requestFactory)
            .build()
    }
}
