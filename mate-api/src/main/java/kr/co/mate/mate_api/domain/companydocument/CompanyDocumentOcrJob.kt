package kr.co.mate.mate_api.domain.companydocument

import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** Spring이 영속적으로 관리하는 회사 문서 OCR 작업의 실행 상태다. */
enum class CompanyDocumentOcrJobStatus {
    PENDING,
    PROCESSING,
    RETRY_WAIT,
    SUCCEEDED,
    FAILED,
}

/** OCR 실패 원인을 재실행으로 회복 가능한지까지 고정한 안전한 분류다. */
enum class CompanyDocumentOcrFailureCategory(
    val retryable: Boolean,
    val requiresReupload: Boolean,
) {
    UNREADABLE(false, true),
    DOCUMENT_TYPE_UNDETERMINED(false, true),
    DOCUMENT_TYPE_MISMATCH(false, true),
    REQUIRED_FIELD_MISSING(false, true),
    INVALID_FIELD_FORMAT(false, true),
    ISSUE_DATE_UNAVAILABLE(false, true),
    ISSUE_DATE_IN_FUTURE(false, true),
    ISSUE_DATE_EXPIRED(false, true),
    LOW_CONFIDENCE(false, true),
    DAMAGED_FILE(false, true),
    UNSUPPORTED_ACTUAL_TYPE(false, true),
    CHECKSUM_MISMATCH(false, true),
    BUSINESS_NUMBER_MISMATCH(false, true),
    PROCESSING_TIMEOUT(true, false),
    ENGINE_UNAVAILABLE(true, false),
    INTERNAL_ERROR(true, false),
    UPSTREAM_UNAVAILABLE(true, false),
    INVALID_RESPONSE(false, false),
}

/** 최초 실행 뒤 5초, 10초, 15초에 재시도하여 총 네 번만 실행하는 고정 정책이다. */
object CompanyDocumentOcrRetryPolicy {
    const val MAX_ATTEMPTS: Int = 4
    private val RETRY_DELAYS = listOf(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(15))

    /** 완료된 시도 번호에 해당하는 다음 실행 시각을 돌려주며 네 번째 시도 뒤에는 재시도하지 않는다. */
    fun nextAttemptAt(
        completedAttempt: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime? {
        require(completedAttempt in 1..MAX_ATTEMPTS) { "OCR attempt must be between 1 and $MAX_ATTEMPTS" }
        return RETRY_DELAYS.getOrNull(completedAttempt - 1)?.let(failedAt::plus)
    }
}

/** 자동 재시도를 소진한 동일 object를 사용자가 다시 요청할 수 있는 보존 경계다. */
object CompanyDocumentOcrManualRetryPolicy {
    val RETENTION_DURATION: Duration = Duration.ofHours(24)
}

/** 외부 처리 결과가 덮어쓸 수 있는 단 하나의 OCR job·문서 version·checksum 조합이다. */
data class CompanyDocumentOcrJobIdentity(
    val jobId: UUID,
    val versionId: UUID,
    val sha256: String,
) {
    init {
        require(SHA256_PATTERN.matches(sha256)) { "OCR checksum must be lowercase SHA-256" }
    }

    /** 문서 checksum은 진단 문자열에서 숨긴다. */
    override fun toString(): String = "CompanyDocumentOcrJobIdentity(jobId=$jobId, versionId=$versionId, checksum=[REDACTED])"

    private companion object {
        val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
    }
}
