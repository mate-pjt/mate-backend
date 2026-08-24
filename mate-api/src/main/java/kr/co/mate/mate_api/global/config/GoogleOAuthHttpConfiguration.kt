package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.cache.Cache
import org.springframework.cache.concurrent.ConcurrentMapCache
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestOperations
import org.springframework.web.client.RestTemplate

/** Google token·JWKS 호출에만 적용되는 timeout과 단일 JWKS cache를 조립한다. */
@Configuration
class GoogleOAuthHttpConfiguration {
    /** authorization code 교환에 사용할 timeout 제한 RestClient를 만든다. */
    @Bean
    @Qualifier("googleOAuthRestClient")
    fun googleOAuthRestClient(properties: GoogleOAuthProperties): RestClient =
        RestClient
            .builder()
            .requestFactory(requestFactory(properties))
            .build()

    /** Nimbus decoder의 JWKS 조회와 key rotation 재조회에 사용할 timeout 제한 client를 만든다. */
    @Bean
    @Qualifier("googleOAuthJwkRestOperations")
    fun googleOAuthJwkRestOperations(properties: GoogleOAuthProperties): RestOperations = RestTemplate(requestFactory(properties))

    /** 한 Google JWKS URI만 보관해 요청마다 key set을 다시 내려받지 않게 한다. */
    @Bean
    @Qualifier("googleOAuthJwkCache")
    fun googleOAuthJwkCache(): Cache = ConcurrentMapCache("googleOAuthJwkSet")

    /** token과 JWKS 호출에 같은 bounded connect/read timeout을 적용한다. */
    private fun requestFactory(properties: GoogleOAuthProperties): SimpleClientHttpRequestFactory =
        SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(properties.connectTimeout)
            setReadTimeout(properties.readTimeout)
        }
}
