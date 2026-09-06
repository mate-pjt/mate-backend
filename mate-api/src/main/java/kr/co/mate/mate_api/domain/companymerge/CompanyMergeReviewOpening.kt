package kr.co.mate.mate_api.domain.companymerge

import java.time.OffsetDateTime

/** 검토를 연 실제 사건이다. timeout과 운영 판정은 source 구성원의 동의를 뜻하지 않는다. */
enum class CompanyMergeReviewOpenOrigin {
    SOURCE_REQUEST,
    SOURCE_ACCEPTED,
    TARGET_PROPOSAL_TIMEOUT,
    IN_PLACE_REGISTRATION,
    ADMIN_REVIEW_REQUIRED,
}

/** source의 제안 거절과 인증 회사의 검토 거절을 구분한다. 기존 null 기록은 종전 검토 거절이다. */
enum class CompanyMergeRejectionOrigin {
    SOURCE_PROPOSAL_DECLINED,
    TARGET_REVIEW_REJECTED,
}

/**
 * 구성원·자료 검토가 열린 시각과 근거다. 개시 사실만 표현하며 구성원 승인·가입·자료 이전을 의미하지 않는다.
 *
 * @property openedAt 실제 신청·수락·timeout·운영 판정으로 검토를 연 시각
 * @property origin 검토를 연 사건의 종류이며 사람의 신청 기록과 시스템 진행을 구분한다.
 */
data class CompanyMergeReviewOpening(
    val openedAt: OffsetDateTime,
    val origin: CompanyMergeReviewOpenOrigin,
)
