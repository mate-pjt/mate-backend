package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI

/** 환경별 credential provider와 endpoint를 사용해 회사 문서 전용 S3 presigner를 조립한다. */
@Configuration
class CompanyDocumentStorageConfiguration {
    /** local dummy credential 또는 실행 환경의 기본 AWS credential chain으로 presigner를 만든다. */
    @Bean(destroyMethod = "close")
    fun companyDocumentS3Presigner(properties: CompanyDocumentStorageProperties): S3Presigner = presigner(properties, properties.endpoint)

    /** Backend와 분리된 OCR runtime이 해석할 수 있는 endpoint로 별도 GET 서명기를 만든다. */
    @Bean(destroyMethod = "close")
    fun companyDocumentOcrS3Presigner(properties: CompanyDocumentStorageProperties): S3Presigner =
        presigner(properties, properties.ocrEndpoint)

    private fun presigner(
        properties: CompanyDocumentStorageProperties,
        endpoint: URI?,
    ): S3Presigner {
        val builder =
            S3Presigner
                .builder()
                .region(Region.of(properties.region))
                .credentialsProvider(credentialsProvider(properties))
                .serviceConfiguration(
                    S3Configuration
                        .builder()
                        .pathStyleAccessEnabled(properties.pathStyleAccess)
                        .build(),
                )
        endpoint?.let(builder::endpointOverride)
        return builder.build()
    }

    /** 업로드 완료 HEAD와 정확한 object version 삭제에 사용할 동기 S3 client를 만든다. */
    @Bean(destroyMethod = "close")
    fun companyDocumentS3Client(properties: CompanyDocumentStorageProperties): S3Client {
        val builder =
            S3Client
                .builder()
                .region(Region.of(properties.region))
                .credentialsProvider(credentialsProvider(properties))
                .overrideConfiguration(
                    ClientOverrideConfiguration
                        .builder()
                        .apiCallTimeout(properties.apiCallTimeout)
                        .apiCallAttemptTimeout(properties.apiCallAttemptTimeout)
                        .build(),
                ).serviceConfiguration(
                    S3Configuration
                        .builder()
                        .pathStyleAccessEnabled(properties.pathStyleAccess)
                        .build(),
                )
        properties.endpoint?.let(builder::endpointOverride)
        return builder.build()
    }

    /** local static credential 또는 실행 환경 기본 credential chain을 선택한다. */
    private fun credentialsProvider(properties: CompanyDocumentStorageProperties): AwsCredentialsProvider =
        if (properties.accessKey != null && properties.secretKey != null) {
            StaticCredentialsProvider.create(AwsBasicCredentials.create(properties.accessKey, properties.secretKey))
        } else {
            DefaultCredentialsProvider.builder().build()
        }
}
