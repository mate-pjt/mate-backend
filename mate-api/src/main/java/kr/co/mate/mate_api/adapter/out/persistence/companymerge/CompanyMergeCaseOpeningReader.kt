package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpening
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord

/** 새 개시 기록을 우선 읽고, 구버전 writer가 저장한 실제 신청만 호환 개시 사실로 해석한다. */
internal fun CompanyMergeCasesRecord.reviewOpening(): CompanyMergeReviewOpening? {
    if (reviewOpenOrigin == "SOURCE_REQUEST" && requestRoundState == "WITHDRAWN") return null
    reviewOpenedAt?.let { return CompanyMergeReviewOpening(it, enumValueOf(requireNotNull(reviewOpenOrigin))) }
    if (!hasActiveRequest()) return null
    val requestedAt = reviewRequestedAt ?: return null
    val origin =
        if (type == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name) {
            CompanyMergeReviewOpenOrigin.IN_PLACE_REGISTRATION
        } else {
            CompanyMergeReviewOpenOrigin.SOURCE_REQUEST
        }
    return CompanyMergeReviewOpening(requestedAt, origin)
}
