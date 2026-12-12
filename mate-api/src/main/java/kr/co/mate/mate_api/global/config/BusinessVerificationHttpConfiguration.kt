package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNaraProperties
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNtsProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.time.Duration

/** 민감한 공식 API credential과 서로 다른 timeout이 일반 RestClient에 섞이지 않도록 client를 분리한다. */
@Configuration
class BusinessVerificationHttpConfiguration {
    @Bean
    @Qualifier("businessVerificationNtsRestClient")
    fun businessVerificationNtsRestClient(properties: BusinessVerificationNtsProperties): RestClient =
        build(properties.baseUrl.toASCIIString(), properties.connectTimeout, properties.readTimeout)

    @Bean
    @Qualifier("businessVerificationNaraRestClient")
    fun businessVerificationNaraRestClient(properties: BusinessVerificationNaraProperties): RestClient =
        build(properties.baseUrl.toASCIIString(), properties.connectTimeout, properties.readTimeout)

    private fun build(
        baseUrl: String,
        connectTimeout: Duration,
        readTimeout: Duration,
    ): RestClient {
        val requestFactory =
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(connectTimeout)
                setReadTimeout(readTimeout)
            }
        return RestClient
            .builder()
            .baseUrl(baseUrl.trimEnd('/'))
            .requestFactory(requestFactory)
            .build()
    }
}
