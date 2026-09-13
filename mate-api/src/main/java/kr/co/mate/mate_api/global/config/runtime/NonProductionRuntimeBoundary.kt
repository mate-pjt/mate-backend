package kr.co.mate.mate_api.global.config.runtime

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.mail.autoconfigure.MailProperties
import org.springframework.core.env.ConfigurableEnvironment

/** 테스트 실행이 운영 외부 작업이나 실제 수신자 메일 발송으로 이어지지 않도록 시작 전에 검사한다. */
internal object NonProductionRuntimeBoundary {
    /**
     * 비운영 환경에서는 자동 실행을 거절하고 SMTP가 신뢰된 테스트 수신함으로만 연결되는지 확인한다.
     * @param environment SSM과 실행 입력이 합성된 설정이며 allowlist는 실행 입력에서 별도로 읽는다
     * @throws IllegalStateException 비운영 외부 실행·메일 경계 위반 시 실제 값을 숨기고 시작을 거절한다
     */
    fun validate(environment: ConfigurableEnvironment) {
        if ("prod" in environment.activeProfiles) return
        try {
            val binder = Binder.get(environment)
            check(binder.bind("mate.runtime.scheduling-enabled", Boolean::class.java).orElse(false) != true) {
                "비운영 환경에서는 스케줄러를 활성화할 수 없습니다."
            }
            check(binder.bind("mate.api.airflow.enabled", Boolean::class.java).orElse(false) != true) {
                "비운영 환경에서는 Airflow를 활성화할 수 없습니다."
            }
            // 실제 자동 설정과 같은 타입으로 읽어 jndiName 같은 relaxed 별칭도 동일하게 검사한다.
            val mail = binder.bind("spring.mail", MailProperties::class.java).orElse(null) ?: return
            validateMail(environment, mail)
        } catch (exception: Exception) {
            // Binder와 placeholder 오류의 원문에는 설정값이 들어갈 수 있으므로 원인 체인을 노출하지 않는다.
            throw IllegalStateException("비운영 런타임 설정 오류: 스케줄러·Airflow·Mailpit 실행 설정을 확인하세요.")
        }
    }

    private fun validateMail(
        environment: ConfigurableEnvironment,
        mail: MailProperties,
    ) {
        val dev = "dev" in environment.activeProfiles
        val automation = "test" in environment.activeProfiles
        // SSM이나 application YAML은 allowlist를 바꿀 수 없고 프로세스를 실행한 운영자만 endpoint를 지정한다.
        val trustedHost = executionValue(environment, "mate.runtime.mailpit-host", "MATE_RUNTIME_MAILPIT_HOST")
        check(!dev || !trustedHost.isNullOrBlank())
        val allowedHosts = trustedHost?.let { setOf(it) } ?: setOf("localhost", "127.0.0.1", "::1")
        check(mail.host in allowedHosts)
        val port = mail.port ?: 25
        val trustedPort = executionValue(environment, "mate.runtime.mailpit-port", "MATE_RUNTIME_MAILPIT_PORT")?.toInt()
        check(port in 1..65535)
        // 자동화 테스트의 loopback 가짜 SMTP는 임시 포트를 사용할 수 있다. 실제 공유 개발은 지정한 포트만 허용한다.
        check(automation || port == (trustedPort ?: 1025))
        check(mail.protocol == "smtp")
        check(mail.jndiName.isNullOrBlank())
        check(!mail.ssl.isEnabled && mail.ssl.bundle.isNullOrBlank())
        check(automation || (mail.username.isNullOrBlank() && mail.password.isNullOrBlank()))
        val properties = mail.properties
        check(properties.keys.all { it in safeSmtpProperties })
        check(properties["mail.smtp.auth"].let { it == null || it == "false" })
        check(properties["mail.smtp.starttls.enable"].let { it == null || it == "false" })
        check(properties["mail.smtp.starttls.required"].let { it == null || it == "false" })
    }

    // 신뢰된 원천에서만 읽고 placeholder는 해석하지 않는다. 원격 정책 키의 relaxed 이름은 SSM 경계에서도 차단한다.
    private fun executionValue(
        environment: ConfigurableEnvironment,
        key: String,
        variable: String,
    ): String? =
        sequenceOf("commandLineArgs", "systemProperties", "systemEnvironment")
            .mapNotNull { source ->
                environment.propertySources[source]?.let { it.getProperty(key) ?: it.getProperty(variable) }?.toString()
            }.firstOrNull()

    private val safeSmtpProperties =
        setOf(
            "mail.smtp.auth",
            "mail.smtp.connectiontimeout",
            "mail.smtp.timeout",
            "mail.smtp.writetimeout",
            "mail.smtp.starttls.enable",
            "mail.smtp.starttls.required",
        )
}
