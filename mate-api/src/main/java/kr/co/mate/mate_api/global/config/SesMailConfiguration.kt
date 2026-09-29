package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.SesMailProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.http.apache5.Apache5HttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.retries.StandardRetryStrategy
import software.amazon.awssdk.services.sesv2.SesV2Client
import software.amazon.awssdk.services.sesv2.SesV2ClientBuilder

/** SES 전용 client와 자격 증명 공급자의 수명을 Spring에 맡긴다. 개발·테스트 프로필에서는 생성하지 않는다. */
@Configuration(proxyBeanMethods = false)
@Profile("prod")
@EnableConfigurationProperties(SesMailProperties::class)
class SesMailConfiguration {
    /**
     * @return 운영 profile의 credential_process를 포함한 기본 체인. 임시 자격 증명 갱신은 SDK가 소유한다.
     * 생성 시 자격 증명을 조회하지 않으며 context 종료 시 공급자도 닫는다.
     */
    @Bean(destroyMethod = "close")
    fun sesMailCredentialsProvider(): DefaultCredentialsProvider = DefaultCredentialsProvider.builder().build()

    /**
     * @param properties 필수 SES 설정과 검증된 timeout
     * @param credentials SES가 소유하는 공급자. 다른 AWS client의 선택과 공유하지 않는다.
     * @return 자동 재제출을 끈 singleton client. 종료 시 SDK가 소유한 HTTP 자원도 함께 닫힌다.
     */
    @Bean(destroyMethod = "close")
    fun sesV2Client(
        properties: SesMailProperties,
        @Qualifier("sesMailCredentialsProvider") credentials: AwsCredentialsProvider,
    ): SesV2Client = clientBuilder(properties, credentials).build()

    /** 연결·시도·전체 대기 한도와 최대 시도 1회를 client 생성 전에 함께 적용한다. */
    internal fun clientBuilder(
        properties: SesMailProperties,
        credentials: AwsCredentialsProvider,
    ): SesV2ClientBuilder =
        SesV2Client
            .builder()
            .region(Region.of(properties.region))
            .credentialsProvider(credentials)
            .httpClientBuilder(
                Apache5HttpClient
                    .builder()
                    .connectionTimeout(properties.connectionTimeout)
                    .connectionAcquisitionTimeout(properties.connectionAcquisitionTimeout)
                    .socketTimeout(properties.socketTimeout),
            ).overrideConfiguration {
                it
                    .apiCallTimeout(properties.apiCallTimeout)
                    .apiCallAttemptTimeout(properties.apiCallAttemptTimeout)
                    // 외부 AWS retry 설정과 무관하게 한 번의 메일 제출만 허용한다.
                    .retryStrategy(StandardRetryStrategy.builder().maxAttempts(1).build())
            }
}
