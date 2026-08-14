package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** Spring이 소유하는 OCR 호출·lease·polling 경계를 환경별로 제한한다. */
@ConfigurationProperties("mate.company-document.ocr")
class CompanyDocumentOcrProperties(
    val baseUrl: URI,
    val internalToken: String,
    val schedulerEnabled: Boolean = true,
    val connectTimeout: Duration = Duration.ofSeconds(3),
    val readTimeout: Duration = Duration.ofSeconds(30),
    val leaseDuration: Duration = Duration.ofSeconds(45),
    val fixedDelay: Duration = Duration.ofSeconds(1),
    val lockAtLeastFor: Duration = Duration.ofMillis(100),
    val lockAtMostFor: Duration = Duration.ofMinutes(1),
) {
    init {
        require(baseUrl.scheme in setOf("http", "https") && !baseUrl.host.isNullOrBlank()) {
            "회사 문서 OCR base URL은 host가 있는 HTTP(S) URL이어야 합니다."
        }
        require(baseUrl.rawQuery == null && baseUrl.rawFragment == null && baseUrl.rawUserInfo == null) {
            "회사 문서 OCR base URL에 query, fragment, user info를 넣을 수 없습니다."
        }
        require(internalToken.length >= 32 && internalToken.none(Char::isWhitespace)) {
            "회사 문서 OCR 내부 token은 공백 없는 32자 이상이어야 합니다."
        }
        require(connectTimeout.isPositive() && connectTimeout <= readTimeout) {
            "회사 문서 OCR 연결 timeout은 양수이고 read timeout 이하여야 합니다."
        }
        require(readTimeout.compareTo(Duration.ofSeconds(30)) == 0) { "회사 문서 OCR read timeout은 30초여야 합니다." }
        require(leaseDuration > readTimeout) { "회사 문서 OCR lease는 read timeout보다 길어야 합니다." }
        require(fixedDelay.isPositive()) { "회사 문서 OCR scheduler 주기는 양수여야 합니다." }
        require(lockAtLeastFor.isPositive() && lockAtLeastFor <= lockAtMostFor) {
            "회사 문서 OCR scheduler lock 범위가 올바르지 않습니다."
        }
    }

    override fun toString(): String =
        "CompanyDocumentOcrProperties(baseUrl=$baseUrl, connectTimeout=$connectTimeout, readTimeout=$readTimeout, " +
            "leaseDuration=$leaseDuration, fixedDelay=$fixedDelay, schedulerEnabled=$schedulerEnabled, " +
            "internalToken=[REDACTED])"
}
