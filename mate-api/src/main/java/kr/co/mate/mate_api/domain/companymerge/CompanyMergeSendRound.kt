package kr.co.mate.mate_api.domain.companymerge

import java.time.OffsetDateTime

/** 실제 발송 회차와 종료 이유다. 이전 제안은 직접 신청 이후 다시 활성화하지 않는다. */
enum class CompanyMergeSendKind { REQUEST, PROPOSAL }

enum class CompanyMergeSendState { ACTIVE, WITHDRAWN, RESPONDED, EXPIRED, SUPERSEDED }

/** 개인정보 없이 현재 회차의 식별값과 발송 내용만 전달한다. */
data class CompanyMergeSendRound(
    val roundId: Long,
    val status: CompanyMergeSendState,
    val sentAt: OffsetDateTime,
    val message: String?,
)

/** 발신 회사의 현재 권한 검사를 통과한 actor에게 적용하는 회차 상태 정책이다. */
class CompanyMergeSendPolicy {
    /**
     * 신청은 실제 검토 진전 전, 제안은 응답 마감 전에만 철회한다. 최초 발송자 개인에게 묶지 않는다.
     * @param kind 신청 또는 최초 제안
     * @param state 현재 회차 상태
     * @param pending 사건이 아직 검토 대기 상태인지 여부
     * @param reviewProgress 실제 결정·대표 승인 또는 신청 외 검토 개시가 있는지 여부
     * @param dueAt 변경하지 않는 원래 마감. 신청 철회 자체에는 마감을 적용하지 않는다.
     * @param now 서버가 잠금 뒤 판정하는 시각
     * @return 현재 회차를 철회할 수 있으면 true
     */
    fun canWithdraw(
        kind: CompanyMergeSendKind,
        state: CompanyMergeSendState?,
        pending: Boolean,
        reviewProgress: Boolean,
        dueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean =
        pending &&
            state == CompanyMergeSendState.ACTIVE &&
            !reviewProgress &&
            (kind == CompanyMergeSendKind.REQUEST || dueAt != null && now.isBefore(dueAt))

    /**
     * 철회된 마지막 회차만 원래 마감 미만에 명시적으로 다시 보낸다. 재발송은 기한을 연장하지 않는다.
     * @param state 마지막 발송 상태
     * @param pending 아직 열린 사건인지 여부
     * @param reviewOpened 다른 경로로 검토가 이미 열린 상태인지 여부
     * @param dueAt 최초 발송에 적용된 고정 보호 마감
     * @param now 서버 기준 시각, 마감 정각은 허용하지 않는다
     * @return 새 회차를 생성할 수 있으면 true
     */
    fun canResend(
        state: CompanyMergeSendState?,
        pending: Boolean,
        reviewOpened: Boolean,
        dueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean = pending && state == CompanyMergeSendState.WITHDRAWN && !reviewOpened && dueAt != null && now.isBefore(dueAt)
}
