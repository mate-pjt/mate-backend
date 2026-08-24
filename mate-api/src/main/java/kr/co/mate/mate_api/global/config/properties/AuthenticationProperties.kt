package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 브라우저 refresh session과 소셜 가입 거래의 수명을 바인딩한다. */
@ConfigurationProperties(prefix = "mate.auth")
class AuthenticationProperties(
    val refreshSessionValidity: Duration = Duration.ofDays(7),
    val socialSignupValidity: Duration = Duration.ofMinutes(15),
    val oauthSessionCompletionValidity: Duration = Duration.ofMinutes(5),
) {
    init {
        requirePositive("refreshSessionValidity", refreshSessionValidity)
        requirePositive("socialSignupValidity", socialSignupValidity)
        requirePositive("oauthSessionCompletionValidity", oauthSessionCompletionValidity)
    }

    /** 인증 수명에 0 또는 음수 duration이 들어오는 것을 막는다. */
    private fun requirePositive(
        name: String,
        value: Duration,
    ) {
        require(!value.isZero && !value.isNegative) { "$name 값은 양수여야 합니다." }
    }
}
