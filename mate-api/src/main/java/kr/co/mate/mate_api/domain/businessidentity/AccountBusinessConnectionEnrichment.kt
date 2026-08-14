package kr.co.mate.mate_api.domain.businessidentity

import java.time.Duration
import java.time.OffsetDateTime

/** 번호-only connection의 나라장터 enrichment durable job 상태다. */
enum class AccountBusinessConnectionEnrichmentStatus {
    PENDING,
    PROCESSING,
    RETRY_WAIT,
    SUCCEEDED,
    FAILED,
    CANCELLED,
}

/** 나라장터 원문이나 자격 증명을 보존하지 않는 안전한 enrichment 실패 분류다. */
enum class AccountBusinessConnectionEnrichmentFailureCategory {
    NARA_UNAVAILABLE,
    NARA_RATE_LIMITED,
    NARA_INVALID_RESPONSE,
    PROCESSING_TIMEOUT,
    INTERNAL_ERROR,
}

/** 최초 실행 뒤 5초, 10초, 15초에 재시도하여 총 네 번만 실행한다. */
object AccountBusinessConnectionEnrichmentPolicy {
    const val MAX_ATTEMPTS: Int = 4
    private val RETRY_DELAYS = listOf(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(15))

    /** 완료된 시도 번호에 대응하는 다음 실행 시각이며 네 번째 시도에는 값이 없다. */
    fun nextAttemptAt(
        completedAttempt: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime? {
        require(completedAttempt in 1..MAX_ATTEMPTS) {
            "Connection enrichment attempt must be between 1 and $MAX_ATTEMPTS"
        }
        return RETRY_DELAYS.getOrNull(completedAttempt - 1)?.let(failedAt::plus)
    }
}

/** 나라장터 업종 code가 active 업종 마스터에 정확히 매핑된 경우에만 만드는 추천 context다. */
class AccountBusinessConnectionIndustryContext(
    val primaryIndustryId: Long,
    sourceIndustryCode: String,
    sourceIndustryName: String?,
    val enrichedAt: OffsetDateTime,
) {
    val sourceIndustryCode: String = sourceIndustryCode.trim()
    val sourceIndustryName: String? = sourceIndustryName?.trim()?.takeIf(String::isNotEmpty)

    init {
        require(primaryIndustryId > 0L) { "Connection context industry ID must be positive" }
        require(this.sourceIndustryCode.isNotBlank() && this.sourceIndustryCode.length <= 20) {
            "Invalid connection context source industry code"
        }
        require(this.sourceIndustryName == null || this.sourceIndustryName.length <= 200) {
            "Invalid connection context source industry name"
        }
    }
}
