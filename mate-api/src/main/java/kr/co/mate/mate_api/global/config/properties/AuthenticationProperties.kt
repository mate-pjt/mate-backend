package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration
import java.util.Base64

/** 이메일 인증 수명, abuse 제한, 서로 분리된 암호 key를 바인딩한다. */
@ConfigurationProperties(prefix = "mate.auth")
class AuthenticationProperties(
    val verificationCodeValidity: Duration,
    val signupGrantValidity: Duration,
    val resendAfter: Duration,
    val verificationHmacKey: String,
    val rateLimitHmacKey: String,
    val mailFrom: String,
    val rateLimits: RateLimitProperties,
    val refreshSessionValidity: Duration = Duration.ofDays(7),
) {
    private val verificationKeyBytes = decodeKey("verification", verificationHmacKey)
    private val rateLimitKeyBytes = decodeKey("rate-limit", rateLimitHmacKey)

    init {
        requirePositive("verificationCodeValidity", verificationCodeValidity)
        requireWholeMinutes("verificationCodeValidity", verificationCodeValidity)
        requirePositive("signupGrantValidity", signupGrantValidity)
        requirePositive("resendAfter", resendAfter)
        requirePositive("refreshSessionValidity", refreshSessionValidity)
        require(!verificationKeyBytes.contentEquals(rateLimitKeyBytes)) { "인증 HMAC key는 서로 달라야 합니다." }
        require(mailFrom.isNotBlank()) { "인증 메일 발신 주소는 필수입니다." }
    }

    /** 내부 key 배열을 변경할 수 없도록 인증번호 HMAC key의 복사본을 반환한다. */
    fun verificationKey(): ByteArray = verificationKeyBytes.clone()

    /** 내부 배열이 외부에서 바뀌지 않도록 이메일·IP 익명화용 HMAC 키의 복사본을 반환한다. */
    fun rateLimitKey(): ByteArray = rateLimitKeyBytes.clone()

    /** 설정 출력에 운영 HMAC key 원문이 포함되지 않게 한다. */
    override fun toString(): String = "AuthenticationProperties(keys=[REDACTED])"

    /** Base64 key를 해석하고 실제 key material이 최소 32바이트인지 검증한다. */
    private fun decodeKey(
        name: String,
        encoded: String,
    ): ByteArray {
        val decoded =
            runCatching { Base64.getDecoder().decode(encoded) }
                .getOrElse { throw IllegalArgumentException("$name HMAC key는 올바른 Base64여야 합니다.", it) }
        require(decoded.size >= 32) { "$name HMAC key는 Base64 decode 후 32바이트 이상이어야 합니다." }
        return decoded
    }

    /** 인증 수명과 cooldown에 0 또는 음수 duration이 들어오는 것을 막는다. */
    private fun requirePositive(
        name: String,
        value: Duration,
    ) {
        require(!value.isZero && !value.isNegative) { "$name 값은 양수여야 합니다." }
    }

    /** 메일에 안내되는 분 단위와 실제 인증 만료시각이 어긋나는 설정을 거부한다. */
    private fun requireWholeMinutes(
        name: String,
        value: Duration,
    ) {
        require(value >= Duration.ofMinutes(1)) { "$name 값은 1분 이상이어야 합니다." }
        require(value.nano == 0 && value.seconds % 60 == 0L) { "$name 값은 정확한 분 단위여야 합니다." }
    }
}

/** 이메일·IP별 인증 요청을 제한하는 집계 기간과 허용 횟수다. */
class RateLimitProperties(
    val emailSendHourlyLimit: Int,
    val emailSendDailyLimit: Int,
    val ipSendHourlyLimit: Int,
    val ipSendDailyLimit: Int,
    val ipVerificationFailureLimit: Int,
    val ipVerificationFailureWindow: Duration,
    val emailIpLoginFailureLimit: Int,
    val ipLoginFailureLimit: Int,
    val loginFailureWindow: Duration,
) {
    init {
        require(
            listOf(
                emailSendHourlyLimit,
                emailSendDailyLimit,
                ipSendHourlyLimit,
                ipSendDailyLimit,
                ipVerificationFailureLimit,
                emailIpLoginFailureLimit,
                ipLoginFailureLimit,
            ).all { it > 0 },
        ) { "인증 rate-limit 허용 횟수는 양수여야 합니다." }
        require(!ipVerificationFailureWindow.isZero && !ipVerificationFailureWindow.isNegative) {
            "인증번호 실패 제한 window는 양수여야 합니다."
        }
        require(!loginFailureWindow.isZero && !loginFailureWindow.isNegative) {
            "로그인 실패 제한 window는 양수여야 합니다."
        }
    }
}
