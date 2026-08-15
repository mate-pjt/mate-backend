package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** 공공조달통계 HTTP bounds와 기존 NARA service key를 문자열 출력에서 숨기는 설정이다. */
@ConfigurationProperties("mate.company-profile.public-statistics")
class PublicProcurementStatisticsProperties(
    val baseUrl: URI = URI.create("https://apis.data.go.kr/1230000/at/PubPrcrmntStatInfoService"),
    val serviceKey: String = "",
    val connectTimeout: Duration = Duration.ofSeconds(3),
    val readTimeout: Duration = Duration.ofSeconds(10),
    val maxResponseBytes: Int = 512 * 1024,
    val pageSize: Int = 100,
    val maxPages: Int = 2,
    val maxRows: Int = 200,
    val maxRequestsPerSecond: Int = 10,
    val parseMargin: Duration = Duration.ofSeconds(3),
) {
    init {
        require(baseUrl.scheme.equals("https", ignoreCase = true)) { "공공조달통계 base URL은 HTTPS여야 합니다." }
        require(connectTimeout.isPositive() && readTimeout.isPositive()) { "공공조달통계 timeout은 양수여야 합니다." }
        require(connectTimeout <= Duration.ofSeconds(10) && readTimeout <= Duration.ofSeconds(30)) {
            "공공조달통계 timeout 상한이 올바르지 않습니다."
        }
        require(maxResponseBytes in 1024..MAX_RESPONSE_BYTES) { "공공조달통계 응답 크기 제한이 올바르지 않습니다." }
        require(pageSize in 1..MAX_PAGE_SIZE && maxPages in 1..MAX_PAGES) {
            "공공조달통계 pagination 제한이 올바르지 않습니다."
        }
        require(maxRows in 1..pageSize * maxPages) { "공공조달통계 row 제한이 pagination 범위를 벗어납니다." }
        require(maxRequestsPerSecond in 1..30 && maxRequestsPerSecond * maxPages <= 30) {
            "공공조달통계 pagination을 포함한 TPS는 공식 상한 이하여야 합니다."
        }
        require(parseMargin.isPositive() && parseMargin <= Duration.ofSeconds(10)) {
            "공공조달통계 parse 여유시간이 올바르지 않습니다."
        }
        require(serviceKey.none(Char::isWhitespace)) { "공공조달통계 service key에 공백을 넣을 수 없습니다." }
    }

    fun isConfigured(): Boolean = serviceKey.isNotBlank()

    /** bounded pagination 한 기간의 최악 외부 대기 예산이다. */
    fun maximumPeriodCallDuration(): Duration = connectTimeout.plus(readTimeout).multipliedBy(maxPages.toLong()).plus(parseMargin)

    override fun toString(): String =
        "PublicProcurementStatisticsProperties(baseUrl=$baseUrl, connectTimeout=$connectTimeout, " +
            "readTimeout=$readTimeout, maxResponseBytes=$maxResponseBytes, pageSize=$pageSize, " +
            "maxPages=$maxPages, maxRows=$maxRows, maxRequestsPerSecond=$maxRequestsPerSecond, " +
            "parseMargin=$parseMargin, serviceKey=[REDACTED])"

    private companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val MAX_PAGE_SIZE = 1000
        const val MAX_PAGES = 10
    }
}
