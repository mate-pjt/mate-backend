package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** 나라장터 조달업체 기본·업종 조회 경계를 관리하며 service key를 문자열 출력에서 숨긴다. */
@ConfigurationProperties("mate.business-verification.nara")
class BusinessVerificationNaraProperties(
    val baseUrl: URI = URI.create("https://apis.data.go.kr/1230000/ao/UsrInfoService02"),
    val serviceKey: String = "",
    val connectTimeout: Duration = Duration.ofSeconds(3),
    val readTimeout: Duration = Duration.ofSeconds(10),
    val maxResponseBytes: Int = 512 * 1024,
    val pageSize: Int = 100,
    val maxPages: Int = 20,
) {
    init {
        requireSecureBaseUrl(baseUrl, "나라장터 사용자정보")
        require(connectTimeout.isPositive() && connectTimeout <= readTimeout) {
            "나라장터 사용자정보 연결 timeout은 양수이고 read timeout 이하여야 합니다."
        }
        require(readTimeout <= Duration.ofSeconds(30)) { "나라장터 사용자정보 read timeout은 30초 이하여야 합니다." }
        require(maxResponseBytes in 1024..MAX_RESPONSE_BYTES) { "나라장터 사용자정보 응답 크기 제한이 올바르지 않습니다." }
        require(pageSize in 1..MAX_PAGE_SIZE) { "나라장터 사용자정보 page size가 올바르지 않습니다." }
        require(maxPages in 1..MAX_PAGES) { "나라장터 사용자정보 최대 page 수가 올바르지 않습니다." }
        require(serviceKey.none(Char::isWhitespace)) { "나라장터 사용자정보 service key에 공백을 넣을 수 없습니다." }
    }

    fun isConfigured(): Boolean = serviceKey.isNotBlank()

    override fun toString(): String =
        "BusinessVerificationNaraProperties(baseUrl=$baseUrl, connectTimeout=$connectTimeout, " +
            "readTimeout=$readTimeout, maxResponseBytes=$maxResponseBytes, pageSize=$pageSize, " +
            "maxPages=$maxPages, serviceKey=[REDACTED])"

    private companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val MAX_PAGE_SIZE = 1000
        const val MAX_PAGES = 100
    }
}

private fun Duration.isPositive(): Boolean = !isZero && !isNegative
