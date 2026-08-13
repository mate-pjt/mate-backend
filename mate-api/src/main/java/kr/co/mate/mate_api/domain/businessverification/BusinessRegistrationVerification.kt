package kr.co.mate.mate_api.domain.businessverification

import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** 사업자등록 공식 검증 job의 영속 실행 상태다. */
enum class BusinessVerificationJobStatus {
    PENDING,
    PROCESSING,
    RETRY_WAIT,
    SUCCEEDED,
    REJECTED,
    FAILED,
}

/** 외부 공식 API를 다시 호출하면 회복할 수 있는 안전한 실패 분류다. */
enum class BusinessVerificationFailureCategory {
    NTS_UNAVAILABLE,
    NTS_RATE_LIMITED,
    NTS_INVALID_RESPONSE,
    NARA_UNAVAILABLE,
    NARA_RATE_LIMITED,
    NARA_INVALID_RESPONSE,
    PROCESSING_TIMEOUT,
    INTERNAL_ERROR,
}

/** 최초 실행 뒤 5초, 10초, 15초에 재시도하여 총 네 번만 실행한다. */
object BusinessVerificationRetryPolicy {
    const val MAX_ATTEMPTS: Int = 4
    private val RETRY_DELAYS = listOf(Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(15))

    /** 완료된 시도 번호에 대응하는 다음 실행 시각이며 네 번째 시도에는 값이 없다. */
    fun nextAttemptAt(
        completedAttempt: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime? {
        require(completedAttempt in 1..MAX_ATTEMPTS) {
            "Verification attempt must be between 1 and $MAX_ATTEMPTS"
        }
        return RETRY_DELAYS.getOrNull(completedAttempt - 1)?.let(failedAt::plus)
    }
}

/** 자동 재시도 소진 뒤 같은 OCR 결과로 수동 검증을 다시 시작할 수 있는 보존 기간이다. */
object BusinessVerificationManualRetryPolicy {
    val RETENTION_DURATION: Duration = Duration.ofHours(24)
}

/** 한 worker 결과가 갱신할 수 있는 공식 검증 job·문서 version·OCR 결과 조합이다. */
data class BusinessVerificationJobIdentity(
    val jobId: UUID,
    val versionId: UUID,
    val ocrResultId: UUID,
)

enum class NtsAuthenticityStatus {
    MATCHED,
    MISMATCHED,
}

/** 국세청 진위확인 API의 `valid` code를 허용된 두 값으로만 제한한다. */
data class NtsValidationEvidence(
    val validCode: String,
    val checkedAt: OffsetDateTime,
) {
    val status: NtsAuthenticityStatus =
        when (validCode) {
            VALID_CODE -> NtsAuthenticityStatus.MATCHED
            INVALID_CODE -> NtsAuthenticityStatus.MISMATCHED
            else -> throw IllegalArgumentException("Unsupported NTS validation code")
        }

    companion object {
        const val VALID_CODE = "01"
        const val INVALID_CODE = "02"
    }
}

enum class NtsBusinessStatus {
    ACTIVE,
    SUSPENDED,
    CLOSED,
}

/** 국세청 상태조회 API의 `b_stt_cd`를 계속·휴업·폐업으로 정규화한다. */
data class NtsBusinessStatusEvidence(
    val statusCode: String,
    val checkedAt: OffsetDateTime,
) {
    val status: NtsBusinessStatus =
        when (statusCode) {
            ACTIVE_CODE -> NtsBusinessStatus.ACTIVE
            SUSPENDED_CODE -> NtsBusinessStatus.SUSPENDED
            CLOSED_CODE -> NtsBusinessStatus.CLOSED
            else -> throw IllegalArgumentException("Unsupported NTS business status code")
        }

    companion object {
        const val ACTIVE_CODE = "01"
        const val SUSPENDED_CODE = "02"
        const val CLOSED_CODE = "03"
    }
}

enum class BusinessVerificationRejectionReason {
    NTS_AUTHENTICITY_MISMATCH,
    BUSINESS_NOT_ACTIVE,
}

enum class NaraCompanyLookupStatus {
    REGISTERED,
    NOT_REGISTERED,
}

/** 나라장터 등록업종의 안전한 정규화 값이며 빈 source 이름은 code 매핑을 막지 않는다. */
class NaraIndustryCandidate(
    val registrationOrder: Int,
    industryCode: String,
    industryName: String?,
    val representative: Boolean,
) {
    val industryCode: String = industryCode.trim()
    val industryName: String? = industryName?.trim()?.takeIf(String::isNotEmpty)

    init {
        require(registrationOrder >= 1) { "Nara industry registration order must be positive" }
        require(this.industryCode.isNotBlank() && this.industryCode.length <= 20) { "Invalid Nara industry code" }
        require(this.industryName == null || this.industryName.length <= 200) { "Invalid Nara industry name" }
    }
}

/** 나라장터 회사 기본정보와 업종 응답에서 화면 제안에 필요한 값만 분리한 모델이다. */
class NaraCompanyProposal(
    val lookupStatus: NaraCompanyLookupStatus,
    val checkedAt: OffsetDateTime,
    companyName: String?,
    representativeName: String?,
    baseAddress: String?,
    detailAddress: String?,
    telephoneNumber: String?,
    val industries: List<NaraIndustryCandidate>,
) {
    val companyName: String? = normalizeOptional(companyName)
    val representativeName: String? = normalizeOptional(representativeName)
    val baseAddress: String? = normalizeOptional(baseAddress)
    val detailAddress: String? = normalizeOptional(detailAddress)
    val telephoneNumber: String? = normalizeOptional(telephoneNumber)

    init {
        requireOptionalLength(this.companyName, 200, "Nara company name")
        requireOptionalLength(this.representativeName, 100, "Nara representative name")
        requireOptionalLength(this.baseAddress, 500, "Nara base address")
        requireOptionalLength(this.detailAddress, 500, "Nara detail address")
        requireOptionalLength(this.telephoneNumber, 30, "Nara telephone number")
        require(industries.map { it.registrationOrder }.distinct().size == industries.size) {
            "Nara industry registration order must be unique"
        }
        if (lookupStatus == NaraCompanyLookupStatus.NOT_REGISTERED) {
            require(
                this.companyName == null &&
                    this.representativeName == null &&
                    this.baseAddress == null &&
                    this.detailAddress == null &&
                    this.telephoneNumber == null &&
                    industries.isEmpty(),
            ) { "Unregistered Nara company cannot contain proposal values" }
        }
    }

    /** 회사 식별 제안값은 진단 문자열에서 숨긴다. */
    override fun toString(): String =
        "NaraCompanyProposal(lookupStatus=$lookupStatus, checkedAt=$checkedAt, " +
            "industryCount=${industries.size}, proposalValues=[REDACTED])"

    private fun requireOptionalLength(
        value: String?,
        maxLength: Int,
        label: String,
    ) {
        require(value == null || (value.isNotBlank() && value.length <= maxLength)) { "Invalid $label" }
    }

    private fun normalizeOptional(value: String?): String? = value?.trim()?.takeIf(String::isNotEmpty)
}

/** 공식 판정 결과의 canonical SHA-256이며 중복 완료와 충돌을 구분한다. */
@JvmInline
value class BusinessVerificationResultDigest(
    val value: String,
) {
    init {
        require(SHA256_PATTERN.matches(value)) { "Verification result digest must be lowercase SHA-256" }
    }

    override fun toString(): String = "[REDACTED]"

    private companion object {
        val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
    }
}
