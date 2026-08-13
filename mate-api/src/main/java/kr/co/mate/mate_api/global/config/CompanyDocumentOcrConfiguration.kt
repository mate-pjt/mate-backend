package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient

/** 내부 FastAPI 호출에만 쓰는 고정 base URL·timeout RestClient를 조립한다. */
@Configuration
class CompanyDocumentOcrConfiguration {
    @Bean
    @Qualifier("companyDocumentOcrRestClient")
    fun companyDocumentOcrRestClient(properties: CompanyDocumentOcrProperties): RestClient {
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
