package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import java.time.Instant

/** 정상 대기·poll 소진·dispatch 오류는 최종 원천/정규화 실패로 바꾸지 않는다. */
enum class NaraRangeFailureCause { SOURCE_FINAL_FAILURE, NORMALIZATION_FINAL_FAILURE }

/** 원천 조회 그룹의 실제 terminal 종류다. */
enum class NaraRangeTerminalType { VERIFIED_SUCCESS, FAILED }

/**
 * 서버 예약과 대조할 terminal 보고 의미다. window/group은 실제 예약에서 취득하며 사용자 입력으로 확대하지 않는다.
 * reportKey는 멱등 식별자일 뿐 인증 토큰이 아니다. 동일 보고 비교에는 모든 필드를 사용한다.
 */
data class NaraRangeTerminalReport(
    val attemptId: Long,
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val attemptGeneration: Long,
    val reportKey: String,
    val type: NaraRangeTerminalType,
    val failureCause: NaraRangeFailureCause? = null,
    val errorCode: String? = null,
)

/** 최초 서버 확정 시각을 가진 기존 결과다. 중복 보고로 시각이나 실패 횟수를 바꾸지 않는다. */
data class NaraRangeAcceptedTerminal(
    val report: NaraRangeTerminalReport,
    val confirmedAt: Instant,
)

/**
 * 같은 group/attempt/run 저장 잠금 경계에서 확인해야 할 facts다. 이 모델 자체는 그 잠금이나 DB 원자성을 보장하지 않는다.
 * claimResetWatermark는 claim 당시 관찰한 정책 순서이고 currentOverlappingResetSequence는 이 예약과 겹친 최신 reset 순서다.
 * leaseExpiresAt은 현재 작업자의 갱신 가능한 처리권 만료, processingDeadlineAt은 첫 claim에서 고정한 전체 처리 마감이다.
 * certificate와 최종 실패 원인은 서버가 실제 검증/작업 상태에서 확인하며 정상 PROCESSING은 failureCause=null이다.
 */
data class NaraRangeAttemptFenceFacts(
    val attemptId: Long,
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val currentAttemptGeneration: Long,
    val claimResetWatermark: Long,
    val currentOverlappingResetSequence: Long,
    val acceptingResults: Boolean,
    val leaseExpiresAt: Instant,
    val processingDeadlineAt: Instant,
    val verifiedCertificateId: String? = null,
    val finalFailureCause: NaraRangeFailureCause? = null,
)

/** 최초 실제 제출 시도부터의 고정 마감이다. 아직 제출 차례가 오지 않은 계획 큐의 대기 기한과 다르다. */
data class NaraRangeSubmissionFenceFacts(
    val submissionDeadlineAt: Instant,
    val usedSubmissionAttempts: Int,
    val maxSubmissionAttempts: Int,
)

/** 새 terminal만 저장할 수 있고, Duplicate는 기존 결과를 반환할 뿐 event를 추가하면 안 된다. */
sealed interface NaraRangeTerminalDecision {
    /** 현재 저장 경계가 최초 terminal을 확정할 수 있다는 판단이며 아직 저장된 결과가 아니다. */
    data class AcceptNew(
        val terminal: NaraRangeAcceptedTerminal,
    ) : NaraRangeTerminalDecision

    /** 이미 저장된 동일 보고다. event를 추가하거나 시각을 갱신하면 안 된다. */
    data class Duplicate(
        val terminal: NaraRangeAcceptedTerminal,
    ) : NaraRangeTerminalDecision

    /** 최초 쓰기 또는 상이한 재보고를 허용하지 않는 이유다. */
    data class Rejected(
        val reason: NaraRangePolicyRejection,
    ) : NaraRangeTerminalDecision
}

/** 갱신 결과는 처리 마감 이하의 lease 시각 또는 쓰기 거절이다. */
sealed interface NaraRangeLeaseDecision {
    /** 기존보다 짧아지지 않고 전체 처리 마감을 넘지 않는 갱신 시각이다. */
    data class Renew(
        val leaseExpiresAt: Instant,
    ) : NaraRangeLeaseDecision

    /** 현재 처리권으로 갱신할 수 없는 이유다. */
    data class Rejected(
        val reason: NaraRangePolicyRejection,
    ) : NaraRangeLeaseDecision
}

/**
 * 이미 수락한 동일 보고의 재응답과 만료 작업자의 신규 쓰기를 구분한다.
 * 실제 lease 취득·세대 증가·인증·terminal event 쓰기는 하지 않는 순수 판단이며 저장 경계가 결과를 원자적으로 집행해야 한다.
 */
object NaraRangeAttemptFence {
    /**
     * 최초 terminal 쓰기만 현재 처리권과 전체 마감으로 검증한다.
     * @param report 이번 보고의 불변 의미
     * @param existing 이미 수락한 보고. null이면 아직 최초 terminal이 없다.
     * @param facts 현재 예약·처리권·실제 인증/최종 실패 facts
     * @param asOf 새 전이를 확정하려는 서버 시각. 중복의 최초 시각을 덮어쓰지 않는다.
     * @return 완전 동일 기존 보고는 만료 후에도 Duplicate, 반대·변경 보고는 충돌, 유효한 최초 보고만 AcceptNew다.
     */
    fun evaluateTerminal(
        report: NaraRangeTerminalReport,
        existing: NaraRangeAcceptedTerminal?,
        facts: NaraRangeAttemptFenceFacts,
        asOf: Instant,
    ): NaraRangeTerminalDecision {
        if (!validReport(report) || report.attemptId != facts.attemptId || report.group != facts.group || report.window != facts.window) {
            return NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT)
        }
        // 멱등 재응답은 상태 전이가 아니므로 이후 lease/deadline 만료와 분리한다.
        if (existing != null) {
            return if (existing.report == report) {
                NaraRangeTerminalDecision.Duplicate(existing)
            } else {
                NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.TERMINAL_CONFLICT)
            }
        }
        // 신규 쓰기만 현재 세대와 겹친 reset, lease 및 고정 처리 마감으로 제한한다.
        checkCurrent(facts, report.attemptGeneration, asOf)?.let { return NaraRangeTerminalDecision.Rejected(it) }
        val outcomeConfirmed =
            when (report.type) {
                NaraRangeTerminalType.VERIFIED_SUCCESS -> !facts.verifiedCertificateId.isNullOrBlank() && asOf >= facts.window.endExclusive
                NaraRangeTerminalType.FAILED -> facts.verifiedCertificateId == null && report.failureCause == facts.finalFailureCause
            }
        if (!outcomeConfirmed) return NaraRangeTerminalDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT)
        return NaraRangeTerminalDecision.AcceptNew(NaraRangeAcceptedTerminal(report, asOf))
    }

    /**
     * 현재 작업자의 lease만 갱신하고 전체 처리 마감은 절대로 늘리지 않는다.
     * @param facts 기존 예약에서 읽은 고정 처리 마감과 현재 lease
     * @param reportedAttemptGeneration 갱신을 요청한 작업자의 세대
     * @param requestedLeaseExpiresAt 원하는 새 lease 만료 시각
     * @param asOf 서버 갱신 판단 시각
     * @return 유효한 현재 처리권이면 고정 마감 이하의 Renew, 만료·구세대이면 Rejected다. 새 claim 발급은 하지 않는다.
     */
    fun renewLease(
        facts: NaraRangeAttemptFenceFacts,
        reportedAttemptGeneration: Long,
        requestedLeaseExpiresAt: Instant,
        asOf: Instant,
    ): NaraRangeLeaseDecision {
        checkCurrent(facts, reportedAttemptGeneration, asOf)?.let { return NaraRangeLeaseDecision.Rejected(it) }
        if (requestedLeaseExpiresAt <= asOf) return NaraRangeLeaseDecision.Rejected(NaraRangePolicyRejection.INVALID_INPUT)
        return NaraRangeLeaseDecision.Renew(minOf(maxOf(requestedLeaseExpiresAt, facts.leaseExpiresAt), facts.processingDeadlineAt))
    }

    /**
     * 원천 실패 횟수와 별개인 최초 제출 이후의 시도 budget을 검증한다.
     * @param facts 최초 실제 제출에서 고정한 마감과 이미 사용한 제출 횟수. 재요청으로 값을 초기화하면 안 된다.
     * @param asOf 서버 제출 판단 시각
     * @return 다음 제출을 허용하면 null, 마감·횟수 소진이면 이유다. 정상 큐 대기 여부는 판정하지 않는다.
     */
    fun checkSubmission(
        facts: NaraRangeSubmissionFenceFacts,
        asOf: Instant,
    ): NaraRangePolicyRejection? =
        when {
            facts.usedSubmissionAttempts < 0 || facts.maxSubmissionAttempts <= 0 -> NaraRangePolicyRejection.INVALID_INPUT
            asOf >= facts.submissionDeadlineAt -> NaraRangePolicyRejection.SUBMISSION_DEADLINE_EXCEEDED
            facts.usedSubmissionAttempts >= facts.maxSubmissionAttempts -> NaraRangePolicyRejection.SUBMISSION_ATTEMPTS_EXHAUSTED
            else -> null
        }

    /**
     * 관리자 재개가 이미 진행 중인 예약을 덮어쓰지 않도록 거절한다.
     * @param hasOverlappingActiveAttempt 재개할 실제 group/구간과 겹친 활성 예약 존재 여부
     * @return 겹친 진행 예약이 없으면 null, 있으면 ACTIVE_ATTEMPT_EXISTS다. 강제 중단은 하지 않는다.
     */
    fun checkResume(hasOverlappingActiveAttempt: Boolean): NaraRangePolicyRejection? =
        if (hasOverlappingActiveAttempt) NaraRangePolicyRejection.ACTIVE_ATTEMPT_EXISTS else null

    /** reset watermark는 겹친 구간만 비교하므로 다른 시간의 재개로 이 작업자를 무효화하지 않는다. 만료 경계는 포함 거절한다. */
    private fun checkCurrent(
        facts: NaraRangeAttemptFenceFacts,
        generation: Long,
        asOf: Instant,
    ): NaraRangePolicyRejection? =
        when {
            facts.attemptId <= 0 ||
                facts.currentAttemptGeneration <= 0 ||
                generation <= 0 ||
                facts.claimResetWatermark < 0 ||
                facts.currentOverlappingResetSequence < 0 -> NaraRangePolicyRejection.INVALID_INPUT
            !facts.acceptingResults -> NaraRangePolicyRejection.ATTEMPT_NOT_ACTIVE
            facts.currentAttemptGeneration != generation -> NaraRangePolicyRejection.STALE_GENERATION
            facts.currentOverlappingResetSequence > facts.claimResetWatermark -> NaraRangePolicyRejection.RESET_SINCE_CLAIM
            asOf >= facts.processingDeadlineAt -> NaraRangePolicyRejection.PROCESSING_DEADLINE_EXCEEDED
            asOf >= facts.leaseExpiresAt -> NaraRangePolicyRejection.LEASE_EXPIRED
            else -> null
        }

    /** 성공은 실패 사유가 없어야 하며 최종 실패는 제한된 코드·종류가 모두 필요하다. 원문 오류 문장을 저장하지 않는다. */
    private fun validReport(report: NaraRangeTerminalReport): Boolean {
        if (report.attemptId <= 0 ||
            report.attemptGeneration <= 0 ||
            report.reportKey.isBlank() ||
            report.reportKey.length > 200
        ) {
            return false
        }
        return when (report.type) {
            NaraRangeTerminalType.VERIFIED_SUCCESS -> report.failureCause == null && report.errorCode == null
            NaraRangeTerminalType.FAILED -> report.failureCause != null && report.errorCode?.matches(ERROR_CODE) == true
        }
    }

    private val ERROR_CODE = Regex("[A-Z][A-Z0-9_.-]{0,99}")
}
