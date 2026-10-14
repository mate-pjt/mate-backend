package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.global.config.properties.AccountBusinessConnectionEnrichmentJobProperties
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationCleanupProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationJobProperties
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNaraProperties
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNtsProperties
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentStorageProperties
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.time.Duration

class PropertiesBindingTest {
    @EnableConfigurationProperties(AirflowProperties::class)
    class AirflowBindingConfiguration

    private val airflowRunner =
        ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration::class.java))
            .withUserConfiguration(AirflowBindingConfiguration::class.java)
            .withPropertyValues(
                "mate.api.airflow.enabled=true",
                "mate.api.airflow.base-url=https://airflow.test.invalid",
                "mate.api.airflow.username=SYNTHETIC_USER",
                "mate.api.airflow.password=SECRET_SENTINEL",
                "mate.api.airflow.manual-dag-id=base",
                "mate.api.airflow.purchase-item-manual-dag-id=items",
                "mate.api.airflow.connect-timeout=3s",
                "mate.api.airflow.read-timeout=10s",
                "mate.api.airflow.retry-delay=0",
            )

    @Test
    fun `service credentials bind and invalid origins or missing credentials fail without exposing values`() {
        airflowRunner.run { context ->
            assertThat(context).hasNotFailed()
            val properties = context.getBean(AirflowProperties::class.java)
            assertThat(properties.username).isEqualTo("SYNTHETIC_USER")
            assertThat(properties.password).isEqualTo("SECRET_SENTINEL")
            assertThat(properties.toString()).doesNotContain("SYNTHETIC_USER", "SECRET_SENTINEL", properties.baseUrl)
        }
        listOf("base-url", "username", "password").forEach { field ->
            airflowRunner.withPropertyValues("mate.api.airflow.$field= ").run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure?.stackTraceToString()).doesNotContain("SECRET_SENTINEL", "SYNTHETIC_USER")
            }
        }
        listOf(
            "http://airflow.test.invalid",
            "https://SECRET_SENTINEL@airflow.test.invalid",
            "https://airflow.test.invalid/path",
            "https://airflow.test.invalid?secret=SECRET_SENTINEL",
            "https://airflow.test.invalid#SECRET_SENTINEL",
            "https://airflow.test.invalid:0",
        ).forEach { origin ->
            airflowRunner.withPropertyValues("mate.api.airflow.base-url=$origin").run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure?.stackTraceToString()).doesNotContain("SECRET_SENTINEL", "SYNTHETIC_USER")
            }
        }
        listOf("http://localhost:8080", "http://127.0.0.1:8080", "http://[::1]:8080").forEach { origin ->
            airflowRunner.withPropertyValues("mate.api.airflow.base-url=$origin").run { assertThat(it).hasNotFailed() }
        }
    }

    @Test
    fun `airflow timeouts reject unbounded and unrepresentable values even while disabled`() {
        listOf("connect-timeout", "read-timeout").forEach { field ->
            listOf("0ms", "-1ms", "999999ns", "2147483648ms", "PT9223372036854775807S").forEach { value ->
                airflowRunner.withPropertyValues("mate.api.airflow.enabled=false", "mate.api.airflow.$field=$value").run { context ->
                    assertThat(context).hasFailed()
                    assertThat(context.startupFailure?.stackTraceToString()).doesNotContain("SECRET_SENTINEL", "SYNTHETIC_USER")
                }
            }
            listOf("1ms", "1500000ns", "2147483647ms").forEach { value ->
                airflowRunner.withPropertyValues("mate.api.airflow.$field=$value").run { assertThat(it).hasNotFailed() }
            }
        }
    }

    private val baseContextRunner =
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration::class.java))
            .withUserConfiguration(AppConfig::class.java)

    private val contextRunner =
        baseContextRunner.withPropertyValues(
            "spring.profiles.active=test",
            "mate.company-document.storage.endpoint=http://localhost:9000",
            "mate.company-document.storage.ocr-endpoint=http://localhost:9000",
            "mate.company-document.storage.bucket=mate-test-company-documents",
            "mate.company-document.storage.path-style-access=true",
            "mate.company-document.storage.sse-required=false",
            "mate.company-document.storage.access-key=synthetic-access",
            "mate.company-document.storage.secret-key=synthetic-secret",
            "mate.company-document.cleanup.scheduler-enabled=true",
            "mate.auth.google.client-id=test-google-client",
            "mate.auth.google.client-secret=test-google-secret",
            "mate.auth.oauth-security.encryption-key=QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8=",
        )

    @Test
    @DisplayName("구매품목 수동 Airflow 기본 DAG ID는 pipeline dag_id와 일치한다")
    fun airflowPurchaseItemManualDagIdBinding() {
        contextRunner.run { context ->
            val airflowProperties = context.getBean(AirflowProperties::class.java)

            assertThat(airflowProperties.purchaseItemManualDagId).isEqualTo("nara_bid_notice_purchase_item_manual")
        }
    }

    @Test
    @DisplayName("JWT 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun jwtPropertiesBinding() {
        contextRunner.run { context ->
            val jwtProperties = context.getBean(JwtProperties::class.java)

            assertThat(jwtProperties.issuer).isEqualTo("mate-api")
            assertThat(jwtProperties.audience).isEqualTo("mate-web")
            assertThat(jwtProperties.accessTokenValidity).isEqualTo(Duration.ofMinutes(30))
            assertThat(jwtProperties.currentSigningKey().id).isEqualTo("test-access-v1")
            assertThat(jwtProperties.previousVerificationKey()).isNull()
        }
    }

    @Test
    @DisplayName("브라우저 인증 HTTP 설정이 test profile 값으로 바인딩된다")
    fun authenticationHttpPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(AuthenticationHttpProperties::class.java)

            assertThat(properties.frontendOrigin).isEqualTo("http://localhost:3000")
            assertThat(properties.refreshCookieSecure).isFalse()
            assertThat(properties.refreshOriginRequired).isFalse()
        }
    }

    @Test
    @DisplayName("회사 문서 저장소 합성 설정은 소비자별 MinIO endpoint와 고정 서명 시간으로 바인딩된다")
    fun companyDocumentStoragePropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(CompanyDocumentStorageProperties::class.java)

            assertThat(properties.endpoint.toString()).isEqualTo("http://localhost:9000")
            assertThat(properties.ocrEndpoint.toString()).isEqualTo("http://localhost:9000")
            assertThat(properties.bucket).isEqualTo("mate-test-company-documents")
            assertThat(properties.pathStyleAccess).isTrue()
            assertThat(properties.sseRequired).isFalse()
            assertThat(properties.presignDuration).isEqualTo(Duration.ofMinutes(10))
            assertThat(properties.ocrPresignDuration).isEqualTo(Duration.ofMinutes(2))
            assertThat(properties.sessionDuration).isEqualTo(Duration.ofMinutes(30))
            assertThat(properties.apiCallTimeout).isEqualTo(Duration.ofSeconds(5))
            assertThat(properties.apiCallAttemptTimeout).isEqualTo(Duration.ofSeconds(3))
            assertThat(properties.versioningRequired).isTrue()
            assertThat(properties.toString()).doesNotContain("synthetic-access", "synthetic-secret")
        }
    }

    @Test
    @DisplayName("회사 문서 OCR test 설정은 30초 호출과 45초 lease를 사용하고 token을 숨긴다")
    fun companyDocumentOcrPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(CompanyDocumentOcrProperties::class.java)

            assertThat(properties.baseUrl.toString()).isEqualTo("http://localhost:8100")
            assertThat(properties.connectTimeout).isEqualTo(Duration.ofSeconds(3))
            assertThat(properties.readTimeout).isEqualTo(Duration.ofSeconds(30))
            assertThat(properties.leaseDuration).isEqualTo(Duration.ofSeconds(45))
            assertThat(properties.toString()).doesNotContain(properties.internalToken)
        }
    }

    @Test
    @DisplayName("회사 문서 cleanup 명시 설정은 enabled이고 무제한 재시도 cap과 lease를 바인딩한다")
    fun companyDocumentCleanupPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(CompanyDocumentCleanupProperties::class.java)

            assertThat(properties.schedulerEnabled).isTrue()
            assertThat(properties.leaseDuration).isEqualTo(Duration.ofMinutes(10))
            assertThat(properties.fixedDelay).isEqualTo(Duration.ofMinutes(1))
            assertThat(properties.firstRetryDelay).isEqualTo(Duration.ofMinutes(1))
            assertThat(properties.secondRetryDelay).isEqualTo(Duration.ofMinutes(5))
            assertThat(properties.thirdRetryDelay).isEqualTo(Duration.ofMinutes(15))
            assertThat(properties.fourthRetryDelay).isEqualTo(Duration.ofHours(1))
            assertThat(properties.fifthRetryDelay).isEqualTo(Duration.ofHours(6))
            assertThat(properties.retryDelayCap).isEqualTo(Duration.ofHours(24))
        }
    }

    @Test
    @DisplayName("회사 문서 cleanup scheduler는 test profile에서만 비활성화된다")
    fun companyDocumentCleanupSchedulerDisabledForTestProfile() {
        baseContextRunner
            .withPropertyValues(
                "spring.profiles.active=test",
                "mate.auth.google.client-id=test-google-client",
                "mate.auth.google.client-secret=test-google-secret",
                "mate.auth.oauth-security.encryption-key=QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8=",
            ).run { context ->
                assertThat(context.getBean(CompanyDocumentCleanupProperties::class.java).schedulerEnabled).isFalse()
            }
    }

    @Test
    @DisplayName("공식 사업자 검증 API 설정은 분리된 timeout과 응답 제한을 사용하고 key를 숨긴다")
    fun businessVerificationPropertiesBinding() {
        contextRunner.run { context ->
            val nts = context.getBean(BusinessVerificationNtsProperties::class.java)
            val nara = context.getBean(BusinessVerificationNaraProperties::class.java)
            val job = context.getBean(BusinessVerificationJobProperties::class.java)

            assertThat(nts.baseUrl.toString()).isEqualTo("https://api.odcloud.kr/api/nts-businessman/v1")
            assertThat(nts.connectTimeout).isEqualTo(Duration.ofSeconds(3))
            assertThat(nts.readTimeout).isEqualTo(Duration.ofSeconds(10))
            assertThat(nts.maxResponseBytes).isEqualTo(262_144)
            assertThat(nara.baseUrl.toString()).isEqualTo("https://apis.data.go.kr/1230000/ao/UsrInfoService02")
            assertThat(nara.pageSize).isEqualTo(100)
            assertThat(nara.maxPages).isEqualTo(20)
            assertThat(job.leaseDuration).isEqualTo(Duration.ofMinutes(5))
            assertThat(nts.toString()).contains("serviceKey=[REDACTED]")
            assertThat(nara.toString()).contains("serviceKey=[REDACTED]")
        }
    }

    @Test
    @DisplayName("번호-only connection 보강 worker 설정은 5분 lease와 bounded scheduler lock을 사용한다")
    fun accountBusinessConnectionEnrichmentPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(AccountBusinessConnectionEnrichmentJobProperties::class.java)

            assertThat(properties.leaseDuration).isEqualTo(Duration.ofMinutes(5))
            assertThat(properties.fixedDelay).isEqualTo(Duration.ofSeconds(1))
            assertThat(properties.lockAtLeastFor).isEqualTo(Duration.ofMillis(100))
            assertThat(properties.lockAtMostFor).isEqualTo(Duration.ofMinutes(6))
        }
    }

    @Test
    @DisplayName("번호-only connection 보강 worker lease는 5분을 초과할 수 없다")
    fun accountBusinessConnectionEnrichmentPropertiesRejectsLongLease() {
        contextRunner
            .withPropertyValues("mate.account-business-connection.enrichment-job.lease-duration=301s")
            .run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("회사 문서 저장소 credential은 access key와 secret key를 함께 요구한다")
    fun companyDocumentStoragePropertiesRejectsPartialCredentials() {
        contextRunner
            .withPropertyValues("mate.company-document.storage.secret-key=")
            .run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("회사 문서 저장소는 bucket versioning과 bounded 호출 timeout을 요구한다")
    fun companyDocumentStoragePropertiesRequireVersioningAndValidTimeouts() {
        contextRunner
            .withPropertyValues("mate.company-document.storage.versioning-required=false")
            .run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.company-document.storage.api-call-timeout=2s",
                "mate.company-document.storage.api-call-attempt-timeout=3s",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정이 bounded 기본값으로 바인딩된다")
    fun authenticationCleanupPropertiesBinding() {
        contextRunner.run { context ->
            val properties = context.getBean(AuthenticationCleanupProperties::class.java)

            assertThat(properties.cron).isEqualTo("0 0 4 * * *")
            assertThat(properties.zone).isEqualTo("UTC")
            assertThat(properties.batchSize).isEqualTo(500)
            assertThat(properties.maxBatchesPerRun).isEqualTo(20)
            assertThat(properties.oauthRetention).isEqualTo(Duration.ofDays(7))
            assertThat(properties.socialSignupRetention).isEqualTo(Duration.ofDays(7))
            assertThat(properties.sessionRetention).isEqualTo(Duration.ofDays(365))
        }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 batch와 실행 횟수의 하한·상한 위반을 각각 거부한다")
    fun authenticationCleanupPropertiesRejectsBounds() {
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.batch-size=0",
            ).run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.batch-size=1001",
            ).run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.max-batches-per-run=0",
            ).run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.max-batches-per-run=101",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 lock 최소 시간이 최대 시간보다 큰 값을 거부한다")
    fun authenticationCleanupPropertiesRejectsInvalidLockRange() {
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.lock-at-least-for=31m",
                "mate.auth.cleanup.lock-at-most-for=30m",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 0 duration을 거부한다")
    fun authenticationCleanupPropertiesRejectsZeroDuration() {
        contextRunner
            .withPropertyValues(
                "mate.auth.cleanup.oauth-retention=0s",
            ).run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("인증 cleanup 설정은 잘못된 cron과 timezone을 각각 거부한다")
    fun authenticationCleanupPropertiesRejectsInvalidSchedule() {
        contextRunner
            .withPropertyValues("mate.auth.cleanup.cron=invalid")
            .run { context -> assertThat(context).hasFailed() }
        contextRunner
            .withPropertyValues("mate.auth.cleanup.zone=Not/AZone")
            .run { context -> assertThat(context).hasFailed() }
    }

    @Test
    @DisplayName("나라장터 API 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun naraMarketPropertiesBinding() {
        contextRunner.run { context ->
            val naraMarketProperties = context.getBean(NaraMarketProperties::class.java)

            assertThat(naraMarketProperties.baseUrl).isEqualTo("https://apis.data.go.kr/1230000")
            assertThat(naraMarketProperties.serviceKey).isNotBlank()
            assertThat(naraMarketProperties.pageSize).isEqualTo(100)
        }
    }

    @Test
    @DisplayName("내부 API 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun internalApiPropertiesBinding() {
        contextRunner.run { context ->
            val internalApiProperties = context.getBean(InternalApiProperties::class.java)

            assertThat(internalApiProperties.ingestionToken).isEmpty()
            assertThat(internalApiProperties.tokenRequired).isFalse()
        }
    }

    @Test
    @DisplayName("내부 API 설정 override 값이 정상적으로 바인딩된다")
    fun internalApiPropertiesOverrideBinding() {
        contextRunner
            .withPropertyValues(
                "mate.internal-api.ingestion-token=override-token",
                "mate.internal-api.token-required=true",
            ).run { context ->
                val internalApiProperties = context.getBean(InternalApiProperties::class.java)

                assertThat(internalApiProperties.ingestionToken).isEqualTo("override-token")
                assertThat(internalApiProperties.tokenRequired).isTrue()
            }
    }

    @Test
    @DisplayName("source payload 처리 설정이 application-api.yml에서 정상적으로 바인딩된다")
    fun sourcePayloadPropertiesBinding() {
        contextRunner.run { context ->
            val sourcePayloadProperties = context.getBean(SourcePayloadProperties::class.java)

            assertThat(sourcePayloadProperties.asyncConcurrency).isEqualTo(4)
            assertThat(sourcePayloadProperties.processingTimeout).isEqualTo(Duration.ofMinutes(5))
            assertThat(sourcePayloadProperties.retryDelay).isEqualTo(Duration.ofMinutes(1))
            assertThat(sourcePayloadProperties.maxProcessingAttempts).isEqualTo(3)
            assertThat(sourcePayloadProperties.recoveryFixedDelay).isEqualTo(Duration.ofMinutes(1))
            assertThat(sourcePayloadProperties.recoveryBatchSize).isEqualTo(100)
            assertThat(sourcePayloadProperties.recoveryLockAtLeastFor).isEqualTo(Duration.ofSeconds(5))
            assertThat(sourcePayloadProperties.recoveryLockAtMostFor).isEqualTo(Duration.ofMinutes(5))
        }
    }

    @Test
    @DisplayName("source payload 처리 설정 override 값이 정상적으로 바인딩된다")
    fun sourcePayloadPropertiesOverrideBinding() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.async-concurrency=2",
                "mate.source-payload.processing-timeout=10m",
                "mate.source-payload.retry-delay=30s",
                "mate.source-payload.max-processing-attempts=5",
                "mate.source-payload.recovery-fixed-delay=2m",
                "mate.source-payload.recovery-batch-size=20",
                "mate.source-payload.recovery-lock-at-least-for=10s",
                "mate.source-payload.recovery-lock-at-most-for=7m",
            ).run { context ->
                val sourcePayloadProperties = context.getBean(SourcePayloadProperties::class.java)

                assertThat(sourcePayloadProperties.asyncConcurrency).isEqualTo(2)
                assertThat(sourcePayloadProperties.processingTimeout).isEqualTo(Duration.ofMinutes(10))
                assertThat(sourcePayloadProperties.retryDelay).isEqualTo(Duration.ofSeconds(30))
                assertThat(sourcePayloadProperties.maxProcessingAttempts).isEqualTo(5)
                assertThat(sourcePayloadProperties.recoveryFixedDelay).isEqualTo(Duration.ofMinutes(2))
                assertThat(sourcePayloadProperties.recoveryBatchSize).isEqualTo(20)
                assertThat(sourcePayloadProperties.recoveryLockAtLeastFor).isEqualTo(Duration.ofSeconds(10))
                assertThat(sourcePayloadProperties.recoveryLockAtMostFor).isEqualTo(Duration.ofMinutes(7))
            }
    }

    @Test
    @DisplayName("source payload 처리 설정은 0 이하 숫자 값을 거부한다")
    fun sourcePayloadPropertiesRejectsNonPositiveNumbers() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.async-concurrency=0",
                "mate.source-payload.max-processing-attempts=0",
                "mate.source-payload.recovery-batch-size=0",
            ).run { context ->
                assertThat(context).hasFailed()
            }
    }

    @Test
    @DisplayName("source payload 처리 설정은 0 이하 duration 값을 거부한다")
    fun sourcePayloadPropertiesRejectsNonPositiveDurations() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.processing-timeout=0s",
                "mate.source-payload.retry-delay=0s",
                "mate.source-payload.recovery-fixed-delay=0s",
                "mate.source-payload.recovery-lock-at-least-for=0s",
                "mate.source-payload.recovery-lock-at-most-for=0s",
            ).run { context ->
                assertThat(context).hasFailed()
            }
    }

    @Test
    @DisplayName("source payload recovery lock 최소 시간은 최대 시간보다 클 수 없다")
    fun sourcePayloadPropertiesRejectsInvalidRecoveryLockRange() {
        contextRunner
            .withPropertyValues(
                "mate.source-payload.recovery-lock-at-least-for=10s",
                "mate.source-payload.recovery-lock-at-most-for=5s",
            ).run { context ->
                assertThat(context).hasFailed()
            }
    }
}
