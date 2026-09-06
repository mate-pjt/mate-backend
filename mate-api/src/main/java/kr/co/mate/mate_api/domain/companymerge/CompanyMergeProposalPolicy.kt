package kr.co.mate.mate_api.domain.companymerge

import java.time.Duration
import java.time.OffsetDateTime

/** 미인증 회사의 신청 권한 보유자가 인증 회사의 합치기 제안에 남기는 실제 응답이다. */
enum class CompanyMergeProposalResponseDecision {
    ACCEPT,
    DECLINE,
}

/** 최초 제안과 응답 기한을 판단한다. 응답과 자동 개시는 마감 정각을 기준으로 겹치지 않는다. */
class CompanyMergeProposalPolicy(
    private val responseDuration: Duration = Duration.ofDays(7),
) {
    init {
        require(!responseDuration.isZero && !responseDuration.isNegative) {
            "Company merge proposal response duration must be positive"
        }
    }

    /**
     * 최초 제안이 저장되는 시각부터 응답 기간을 계산한다. 재전송에는 저장된 기한을 사용한다.
     *
     * @param proposedAt 최초 제안과 알림을 함께 저장할 때 Clock에서 얻은 기준 시각
     * @return source가 응답할 수 없는 첫 시각이며, 이 시각부터 무응답 자동 개시가 가능하다.
     */
    fun calculateResponseDueAt(proposedAt: OffsetDateTime): OffsetDateTime = proposedAt.plus(responseDuration)

    /**
     * 기존 보호 기간 안의 미신청 case에만 최초 제안을 허용해 종료된 보호를 되살리거나 기한을 반복 연장하지 않는다.
     *
     * @param caseType 원본 회사와 인증 회사가 서로 다른지 구분하는 case 종류
     * @param status 현재 저장된 case 상태
     * @param reviewOpened 실제 신청 또는 별도 개시 기록으로 이미 검토가 열렸으면 true
     * @param proposedAt 기존 제안 시각이며, null이면 아직 제안하지 않았다.
     * @param decisionDueAt 최초 인증에서 정한 source 신청 보호 기한이며, null이면 제안할 수 없다.
     * @param now 현재 Clock 시각이며, 보호 마감 정각에는 최초 제안을 허용하지 않는다.
     * @return 최초 제안을 만들 수 있으면 true, 기존 제안·개시·종료 또는 보호 만료 상태면 false
     */
    fun canPropose(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        proposedAt: OffsetDateTime?,
        decisionDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean =
        caseType == CompanyMergeCaseType.CROSS_COMPANY &&
            status == CompanyMergeCaseStatus.REVIEW_PENDING &&
            !reviewOpened &&
            proposedAt == null &&
            decisionDueAt != null &&
            now.isBefore(decisionDueAt)

    /**
     * 최초 제안 이후 응답 기한 미만에만 수락·거절을 허용한다. 기존 응답을 다시 덮어쓰지 않는다.
     *
     * @param caseType 원본 회사와 인증 회사가 서로 다른지 구분하는 case 종류
     * @param status 현재 저장된 case 상태
     * @param reviewOpened 신청·수락·timeout·운영 판정으로 이미 검토가 열렸으면 true
     * @param proposedAt 최초 제안 시각이며, null이면 응답할 제안이 없다.
     * @param responseDueAt 최초 제안에서 확정한 응답 기한이며, null이면 응답할 수 없다.
     * @param responseDecision 기존 실제 응답이며, null이면 아직 응답하지 않았다.
     * @param now 현재 Clock 시각이며, 제안 시각 이상이고 응답 기한 미만이어야 한다.
     * @return 아직 열리지 않은 검토의 미응답 제안에 기한 내 응답할 수 있으면 true
     */
    fun canRespond(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        proposedAt: OffsetDateTime?,
        responseDueAt: OffsetDateTime?,
        responseDecision: CompanyMergeProposalResponseDecision?,
        now: OffsetDateTime,
    ): Boolean =
        hasPendingResponse(caseType, status, reviewOpened, proposedAt, responseDueAt, responseDecision) &&
            !now.isBefore(requireNotNull(proposedAt)) &&
            now.isBefore(requireNotNull(responseDueAt))

    /**
     * 응답 마감 정각부터 미응답 제안의 검토만 자동 개시하도록 판단한다. 구성원 결정이나 이전은 허용하지 않는다.
     *
     * @param caseType 원본 회사와 인증 회사가 서로 다른지 구분하는 case 종류
     * @param status 현재 저장된 case 상태
     * @param reviewOpened 이미 검토가 열렸으면 true이며, 같은 timeout을 다시 처리할 수 없다.
     * @param proposedAt 최초 제안 시각이며, null이면 제안 무응답 정책을 적용하지 않는다.
     * @param responseDueAt 최초 제안에서 확정한 응답 기한이며, null이면 자동 개시할 수 없다.
     * @param responseDecision 기존 실제 응답이며, 수락·거절한 제안은 자동 개시 대상이 아니다.
     * @param now 현재 Clock 시각이며, 응답 마감 정각을 포함해 그 이후를 판단한다.
     * @return 응답 기한이 지난 미응답 제안의 검토를 처음 열 수 있으면 true
     */
    fun canOpenAfterTimeout(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        proposedAt: OffsetDateTime?,
        responseDueAt: OffsetDateTime?,
        responseDecision: CompanyMergeProposalResponseDecision?,
        now: OffsetDateTime,
    ): Boolean =
        hasPendingResponse(caseType, status, reviewOpened, proposedAt, responseDueAt, responseDecision) &&
            !now.isBefore(requireNotNull(responseDueAt))

    /** 제안·기한이 완전한 CROSS case에서 아직 응답하거나 검토를 열지 않았는지 확인한다. */
    private fun hasPendingResponse(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        proposedAt: OffsetDateTime?,
        responseDueAt: OffsetDateTime?,
        responseDecision: CompanyMergeProposalResponseDecision?,
    ): Boolean =
        caseType == CompanyMergeCaseType.CROSS_COMPANY &&
            status == CompanyMergeCaseStatus.REVIEW_PENDING &&
            !reviewOpened &&
            proposedAt != null &&
            responseDueAt != null &&
            responseDueAt.isAfter(proposedAt) &&
            responseDecision == null
}
