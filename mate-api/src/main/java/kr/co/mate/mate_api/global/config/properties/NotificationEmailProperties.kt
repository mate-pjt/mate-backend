package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.util.Base64

/** 알림 수신 이메일 인증의 발신 주소와 HMAC runtime key를 검증해 제공한다. */
@ConfigurationProperties(prefix = "mate.notification-email")
class NotificationEmailProperties(
    val from: String,
    verificationKey: String,
) {
    private val decodedVerificationKey = decodeKey(verificationKey)

    init {
        require(from.isNotBlank()) { "from 값은 비어 있을 수 없습니다." }
    }

    /** 호출자가 key 배열을 변경하지 못하도록 HMAC key 사본을 반환한다. */
    fun verificationKey(): ByteArray = decodedVerificationKey.copyOf()

    /** Base64로 전달된 256비트 key만 허용해 짧거나 형식이 잘못된 운영 secret을 시작 시 거부한다. */
    private fun decodeKey(value: String): ByteArray {
        val decoded = runCatching { Base64.getDecoder().decode(value) }.getOrNull()
        require(decoded?.size == VERIFICATION_KEY_BYTES) { "verificationKey는 Base64로 인코딩한 32바이트 값이어야 합니다." }
        return decoded
    }

    private companion object {
        const val VERIFICATION_KEY_BYTES = 32
    }
}
