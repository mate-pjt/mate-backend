package kr.co.mate.mate_api.application.port.out.businessverification

import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRejectionReason
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationResultDigest
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRetryPolicy
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyProposal
import kr.co.mate.mate_api.domain.businessverification.NtsAuthenticityStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatusEvidence
import kr.co.mate.mate_api.domain.businessverification.NtsValidationEvidence
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** OCR 성공 뒤 국세청·나라장터 공식 검증 job의 짧은 transaction과 lease 전이를 제공한다. */
interface BusinessRegistrationVerificationPersistencePort {
    /** 적용된 OCR 결과에 최초 검증 generation을 만들고 문서를 검증 대기로 전환한다. */
    fun enqueueInitial(command: EnqueueInitialBusinessVerificationCommand): BusinessVerificationEnqueueOutcome

    /** OCR 결과는 적용됐지만 최초 generation이 없는 crash gap 한 건을 잠금 대기 없이 복구한다. */
    fun recoverNextOrphanedOcrSuccess(command: RecoverOrphanedBusinessVerificationCommand): BusinessVerificationEnqueueOutcome

    /** 자동 재시도를 소진한 동일 OCR 결과에 사용자 요청 generation을 멱등하게 만든다. */
    fun createManualRetry(command: CreateManualBusinessVerificationRetryCommand): BusinessVerificationManualRetryOutcome

    /** due 또는 만료 lease 한 건을 잠금 대기 없이 선점한다. */
    fun claimNext(command: ClaimBusinessVerificationJobCommand): BusinessVerificationJobClaim?

    /** 현재 lease의 일시 실패를 5·10·15초 정책에 맞춰 다시 예약한다. */
    fun scheduleRetry(command: ScheduleBusinessVerificationRetryCommand): Boolean

    /** 국세청 통과와 나라장터 제안값을 현재 lease에 한 번만 적용한다. */
    fun completeAccepted(command: CompleteAcceptedBusinessVerificationCommand): BusinessVerificationCompletionOutcome

    /** 국세청 불일치 또는 휴·폐업 판정을 현재 lease에 한 번만 적용한다. */
    fun completeRejected(command: CompleteRejectedBusinessVerificationCommand): BusinessVerificationCompletionOutcome

    /** 네 번째 일시 실패를 수동 재시도 가능한 terminal 실패로 확정한다. */
    fun markFailed(command: FailBusinessVerificationCommand): Boolean

    /** worker가 사라진 네 번째 실행을 lease 만료 뒤 terminal 실패로 회수한다. */
    fun failNextExhaustedLease(command: FailExhaustedBusinessVerificationLeaseCommand): Boolean
}

data class EnqueueInitialBusinessVerificationCommand(
    val jobId: UUID,
    val versionId: UUID,
    val ocrResultId: UUID,
)

data class RecoverOrphanedBusinessVerificationCommand(
    val jobId: UUID,
)

enum class BusinessVerificationEnqueueOutcome {
    APPLIED,
    ALREADY_ENQUEUED,
    REJECTED,
}

data class BusinessVerificationJobRecord(
    val identity: BusinessVerificationJobIdentity,
    val verificationGeneration: Int,
)

/** 수동 generation 생성 결과를 멱등 재생·충돌·보존 만료로 구분한다. */
sealed interface BusinessVerificationManualRetryOutcome {
    data class Created(
        val job: BusinessVerificationJobRecord,
    ) : BusinessVerificationManualRetryOutcome

    data class Replayed(
        val job: BusinessVerificationJobRecord,
    ) : BusinessVerificationManualRetryOutcome

    data object NotFound : BusinessVerificationManualRetryOutcome

    data object NotEligible : BusinessVerificationManualRetryOutcome

    data object RetryExpired : BusinessVerificationManualRetryOutcome

    data object IdempotencyConflict : BusinessVerificationManualRetryOutcome
}

data class CreateManualBusinessVerificationRetryCommand(
    val jobId: UUID,
    val ownerAccountId: Long,
    val documentId: UUID,
    val versionId: UUID,
    val idempotencyKey: UUID,
) {
    init {
        require(ownerAccountId > 0L) { "Verification retry owner account ID must be positive" }
    }
}

data class ClaimBusinessVerificationJobCommand(
    val leaseOwner: UUID,
    val leaseDuration: Duration,
) {
    init {
        require(!leaseDuration.isZero && !leaseDuration.isNegative && leaseDuration <= Duration.ofMinutes(5)) {
            "Verification lease duration must be between zero and five minutes"
        }
    }
}

/** 공식 API 호출에 필요한 OCR 핵심 세 값만 가진 불변 claim snapshot이다. */
class BusinessVerificationJobClaim(
    val identity: BusinessVerificationJobIdentity,
    val verificationGeneration: Int,
    val attemptCount: Int,
    val leaseOwner: UUID,
    val leaseUntil: OffsetDateTime,
    val businessNumber: String,
    val representativeName: String,
    val openingDate: String,
) {
    init {
        require(BUSINESS_NUMBER_PATTERN.matches(businessNumber)) { "Business number must contain ten digits" }
        require(representativeName.isNotBlank() && representativeName.length <= 100) {
            "Invalid representative name"
        }
        require(OPENING_DATE_PATTERN.matches(openingDate)) { "Opening date must use yyyyMMdd" }
    }

    /** 국세청 요청값은 진단 문자열에서 숨긴다. */
    override fun toString(): String =
        "BusinessVerificationJobClaim(identity=$identity, verificationGeneration=$verificationGeneration, " +
            "attemptCount=$attemptCount, leaseOwner=$leaseOwner, leaseUntil=$leaseUntil, ntsInputs=[REDACTED])"

    private companion object {
        val BUSINESS_NUMBER_PATTERN = Regex("^[0-9]{10}$")
        val OPENING_DATE_PATTERN = Regex("^[0-9]{8}$")
    }
}

data class ScheduleBusinessVerificationRetryCommand(
    val identity: BusinessVerificationJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failureCategory: BusinessVerificationFailureCategory,
) {
    init {
        require(attemptCount in 1 until BusinessVerificationRetryPolicy.MAX_ATTEMPTS) {
            "Exhausted verification job cannot be retried"
        }
    }
}

/** 공식 검증 통과 결과와 나라장터 안전 제안값을 저장하는 CAS 입력이다. */
class CompleteAcceptedBusinessVerificationCommand(
    val identity: BusinessVerificationJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val resultId: UUID,
    val ntsValidation: NtsValidationEvidence,
    val ntsBusinessStatus: NtsBusinessStatusEvidence,
    val naraProposal: NaraCompanyProposal,
    val resultDigest: BusinessVerificationResultDigest,
    val completedAt: OffsetDateTime,
) {
    init {
        require(ntsValidation.status == NtsAuthenticityStatus.MATCHED) {
            "Accepted verification requires matched NTS validation"
        }
        require(ntsBusinessStatus.status == NtsBusinessStatus.ACTIVE) {
            "Accepted verification requires active business status"
        }
        require(attemptCount in 1..BusinessVerificationRetryPolicy.MAX_ATTEMPTS) {
            "Invalid verification completion attempt"
        }
        require(!ntsValidation.checkedAt.isAfter(completedAt)) { "NTS validation cannot finish after completion" }
        require(!ntsBusinessStatus.checkedAt.isAfter(completedAt)) { "NTS status cannot finish after completion" }
        require(!naraProposal.checkedAt.isAfter(completedAt)) { "Nara lookup cannot finish after completion" }
    }

    override fun toString(): String =
        "CompleteAcceptedBusinessVerificationCommand(identity=$identity, leaseOwner=$leaseOwner, " +
            "attemptCount=$attemptCount, resultId=$resultId, completedAt=$completedAt, result=[REDACTED])"
}

/** 국세청 불일치 또는 비계속사업자 판정을 저장하는 CAS 입력이다. */
class CompleteRejectedBusinessVerificationCommand(
    val identity: BusinessVerificationJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val resultId: UUID,
    val ntsValidation: NtsValidationEvidence,
    val ntsBusinessStatus: NtsBusinessStatusEvidence?,
    val rejectionReason: BusinessVerificationRejectionReason,
    val resultDigest: BusinessVerificationResultDigest,
    val completedAt: OffsetDateTime,
) {
    init {
        require(attemptCount in 1..BusinessVerificationRetryPolicy.MAX_ATTEMPTS) {
            "Invalid verification rejection attempt"
        }
        when (rejectionReason) {
            BusinessVerificationRejectionReason.NTS_AUTHENTICITY_MISMATCH -> {
                require(ntsValidation.status == NtsAuthenticityStatus.MISMATCHED && ntsBusinessStatus == null) {
                    "NTS mismatch must not have a business status result"
                }
            }
            BusinessVerificationRejectionReason.BUSINESS_NOT_ACTIVE -> {
                require(ntsValidation.status == NtsAuthenticityStatus.MATCHED) {
                    "Inactive rejection requires matched validation"
                }
                require(ntsBusinessStatus != null && ntsBusinessStatus.status != NtsBusinessStatus.ACTIVE) {
                    "Inactive rejection requires suspended or closed status"
                }
            }
        }
        require(!ntsValidation.checkedAt.isAfter(completedAt)) { "NTS validation cannot finish after completion" }
        require(ntsBusinessStatus == null || !ntsBusinessStatus.checkedAt.isAfter(completedAt)) {
            "NTS status cannot finish after completion"
        }
    }

    override fun toString(): String =
        "CompleteRejectedBusinessVerificationCommand(identity=$identity, leaseOwner=$leaseOwner, " +
            "attemptCount=$attemptCount, resultId=$resultId, rejectionReason=$rejectionReason, " +
            "completedAt=$completedAt, result=[REDACTED])"
}

enum class BusinessVerificationCompletionOutcome {
    APPLIED,
    ALREADY_APPLIED,
    REJECTED,
}

data class FailBusinessVerificationCommand(
    val identity: BusinessVerificationJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failureCategory: BusinessVerificationFailureCategory,
) {
    init {
        require(attemptCount == BusinessVerificationRetryPolicy.MAX_ATTEMPTS) {
            "Verification failure must use all automatic attempts"
        }
    }
}

class FailExhaustedBusinessVerificationLeaseCommand
