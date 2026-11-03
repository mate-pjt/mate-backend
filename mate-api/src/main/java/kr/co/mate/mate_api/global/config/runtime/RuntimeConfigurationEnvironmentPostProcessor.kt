package kr.co.mate.mate_api.global.config.runtime

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.EnumerablePropertySource
import java.util.Base64

/** 원격 설정 로딩 후, DataSource와 업무 Bean 생성 전에 환경 경계와 필수 설정의 존재를 확인한다. */
class RuntimeConfigurationEnvironmentPostProcessor :
    EnvironmentPostProcessor,
    Ordered {
    /**
     * Config Data를 모두 읽은 직후 실행되어 잘못된 설정으로 DB 연결을 만들지 않게 한다.
     * @return ConfigDataEnvironmentPostProcessor 바로 다음 순서
     */
    override fun getOrder(): Int = ConfigDataEnvironmentPostProcessor.ORDER + 1

    /**
     * dev/prod는 환경별 원격 경로를 요구하고, 폐기한 local 실행과 test의 AWS 경로 사용을 거절한다.
     * @param environment Config Data 및 실행 환경변수 우선순위가 적용된 설정
     * @param application 아직 Bean을 생성하지 않은 Spring 애플리케이션
     * @throws IllegalStateException 프로필·경로·필수 키·DB 연결 계약 위반 시 값 없이 실패한다
     */
    override fun postProcessEnvironment(
        environment: ConfigurableEnvironment,
        application: SpringApplication,
    ) {
        val profiles = environment.activeProfiles.toSet()
        check("local" !in profiles) { "local 프로필은 제거되었습니다. Mac 개발 실행은 dev 프로필과 Parameter Store를 사용하세요." }
        check(profiles.intersect(setOf("dev", "prod", "test")).size <= 1) {
            "dev/prod/test 프로필을 함께 활성화할 수 없습니다."
        }
        val serverProfiles = profiles.intersect(setOf("dev", "prod"))
        val remote = environment.propertySources.filter { it.name.startsWith("aws-parameterstore:") }
        NonProductionRuntimeBoundary.validate(environment)
        if (serverProfiles.isEmpty()) {
            check(remote.isEmpty()) { "dev/prod 이외의 실행에서는 Parameter Store 설정을 읽을 수 없습니다." }
            return
        }
        val profile = serverProfiles.single()
        val path = "/mate/${if (profile == "prod") "prod" else "test"}/backend/"
        check(remote.size == 1 && remote.single().name == "aws-parameterstore:$path") {
            "서버 프로필에 맞는 필수 Parameter Store 경로가 필요합니다."
        }
        val source = remote.single() as? EnumerablePropertySource<*>
        check(source != null) { "Parameter Store 설정 키 목록이 필요합니다." }

        // 원격 필수 키의 존재와 최종 값을 모두 확인하여 YAML의 개발용 기본값으로 누락을 숨기지 않는다.
        val required = commonRequired + if (profile == "prod") productionMailRequired else developmentMailRequired
        required.forEach { key ->
            check(key in source.propertyNames && !source.getProperty(key)?.toString().isNullOrBlank()) {
                "Parameter Store 필수 설정 누락: $key"
            }
            requiredValue(environment, key)
        }
        RuntimeDatabaseBoundary.validate(
            profile,
            requiredValue(environment, "spring.datasource.url"),
            requiredValue(environment, "spring.datasource.username"),
        )
        forbiddenDatasourceOverrides.forEach { key ->
            val value =
                runCatching { environment.getProperty(key) }
                    .getOrElse { throw IllegalStateException("DB 설정 해석 오류: $key") }
            check(value.isNullOrBlank()) { "별도 DB 접속 덮어쓰기는 허용하지 않습니다: $key" }
        }
        // 외부 driver 옵션은 계속 금지한다. Backend 고정 정책은 환경을 우회 허용하지 않고 Bean 초기화 때 적용한다.
        val dataSourceProperties =
            runCatching {
                Binder
                    .get(environment)
                    .bind("spring.datasource.hikari.data-source-properties", Bindable.mapOf(String::class.java, String::class.java))
                    .orElse(emptyMap())
            }.getOrElse { throw IllegalStateException("별도 DB driver 속성은 허용하지 않습니다.") }
        check(dataSourceProperties.isNullOrEmpty()) { "별도 DB driver 속성은 허용하지 않습니다." }
        validateKey(environment, "mate.notification-email.verification-key", exact = true)
        validateKey(environment, "mate.auth.oauth-security.encryption-key", exact = true)
        validateKey(environment, "mate.jwt.current-key.base64-key", exact = false)
    }

    // 예외 원문에는 해결되지 않은 placeholder나 비밀값이 들어갈 수 있어 키 이름만 남긴다.
    private fun requiredValue(
        environment: ConfigurableEnvironment,
        key: String,
    ): String {
        val value = runCatching { environment.getProperty(key) }.getOrNull()
        check(!value.isNullOrBlank()) { "런타임 필수 설정 누락 또는 오류: $key" }
        return value
    }

    // Binder가 키를 포함한 예외를 만들기 전에 암호키 형식만 검사하며 실패 원인을 이어 붙이지 않는다.
    private fun validateKey(
        environment: ConfigurableEnvironment,
        key: String,
        exact: Boolean,
    ) {
        val decoded = runCatching { Base64.getDecoder().decode(requiredValue(environment, key)) }.getOrNull()
        check(decoded != null && if (exact) decoded.size == 32 else decoded.size >= 32) { "암호키 형식 오류: $key" }
    }

    private companion object {
        val commonRequired =
            setOf(
                "spring.datasource.url",
                "spring.datasource.username",
                "spring.datasource.password",
                "mate.notification-email.from",
                "mate.notification-email.verification-key",
                "mate.company-membership.invitation-mail.from",
                "mate.business-verification.nts.service-key",
                "mate.business-verification.nara.service-key",
                "mate.api.nara-market.service-key",
                "mate.company-document.ocr.base-url",
                "mate.company-document.ocr.internal-token",
                "mate.company-document.storage.bucket",
                "mate.auth.http.frontend-origin",
                "mate.auth.http.allowed-frontend-origins",
                "mate.auth.google.client-id",
                "mate.auth.google.client-secret",
                "mate.auth.google.redirect-uri",
                "mate.auth.oauth-security.encryption-key",
                "mate.jwt.current-key.id",
                "mate.jwt.current-key.base64-key",
                "mate.internal-api.ingestion-token",
            )
        val developmentMailRequired = setOf("spring.mail.host", "spring.mail.port")
        val productionMailRequired = setOf("mate.mail.ses.region", "mate.mail.ses.configuration-set-name")
        val forbiddenDatasourceOverrides =
            setOf(
                "spring.datasource.jndi-name",
                "spring.datasource.type",
                "spring.datasource.driver-class-name",
                "spring.datasource.hikari.jdbc-url",
                "spring.datasource.hikari.username",
                "spring.datasource.hikari.password",
                "spring.datasource.hikari.data-source-class-name",
                "spring.datasource.hikari.data-source-jndi",
            )
    }
}
