package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** 국세청 진위·상태조회 호출 경계를 관리하며 service key를 문자열 출력에서 숨긴다. */
@ConfigurationProperties("mate.business-verification.nts")
class BusinessVerificationNtsProperties(
    val baseUrl: URI = URI.create("https://api.odcloud.kr/api/nts-businessman/v1"),
    val serviceKey: String = "",
    val connectTimeout: Duration = Duration.ofSeconds(3),
    val readTimeout: Duration = Duration.ofSeconds(10),
    val maxResponseBytes: Int = 256 * 1024,
) {
    init {
        requireSecureBaseUrl(baseUrl, "국세청")
        require(connectTimeout.isPositive() && connectTimeout <= readTimeout) {
            "국세청 연결 timeout은 양수이고 read timeout 이하여야 합니다."
        }
        require(readTimeout <= Duration.ofSeconds(30)) { "국세청 read timeout은 30초 이하여야 합니다." }
        require(maxResponseBytes in 1024..MAX_RESPONSE_BYTES) { "국세청 응답 크기 제한이 올바르지 않습니다." }
        require(serviceKey.none(Char::isWhitespace)) { "국세청 service key에 공백을 넣을 수 없습니다." }
    }

    fun isConfigured(): Boolean = serviceKey.isNotBlank()

    override fun toString(): String =
        "BusinessVerificationNtsProperties(baseUrl=$baseUrl, connectTimeout=$connectTimeout, " +
            "readTimeout=$readTimeout, maxResponseBytes=$maxResponseBytes, serviceKey=[REDACTED])"

    private companion object {
        const val MAX_RESPONSE_BYTES = 1024 * 1024
    }
}

internal fun requireSecureBaseUrl(
    baseUrl: URI,
    sourceName: String,
) {
    require(baseUrl.scheme == "https" && !baseUrl.host.isNullOrBlank()) {
        "$sourceName base URL은 host가 있는 HTTPS URL이어야 합니다."
    }
    require(baseUrl.rawQuery == null && baseUrl.rawFragment == null && baseUrl.rawUserInfo == null) {
        "$sourceName base URL에 query, fragment, user info를 넣을 수 없습니다."
    }
}

private fun Duration.isPositive(): Boolean = !isZero && !isNegative
