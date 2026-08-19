package kr.co.mate.mate_api.domain.bid.entity.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.service.BidNoticeClassificationIdentityPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** NOTICE 또는 분류별 기초금액 scope와 optional 분류번호의 유효한 조합을 보장한다. */
@ConsistentCopyVisibility
data class BidNoticeBaseAmountIdentity private constructor(
    val scope: BidNoticeBaseAmountScope,
    val bidClassificationNo: String?,
) {
    companion object {
        /** 공고 전체에 적용되는 NOTICE identity를 생성한다. */
        fun notice(): BidNoticeBaseAmountIdentity =
            BidNoticeBaseAmountIdentity(
                scope = BidNoticeBaseAmountScope.NOTICE,
                bidClassificationNo = null,
            )

        /** 정규화된 양의 decimal 분류번호로 CLASSIFICATION identity를 생성한다. */
        fun classification(bidClassificationNo: String): BidNoticeBaseAmountIdentity {
            if (
                !BidNoticeClassificationIdentityPolicy.isCanonical(bidClassificationNo) ||
                bidClassificationNo.length > MAX_BASE_AMOUNT_CLASSIFICATION_LENGTH
            ) {
                throw MateException(
                    GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    "기초금액 분류번호는 정규화된 양의 decimal 문자열이어야 합니다.",
                )
            }
            return BidNoticeBaseAmountIdentity(
                scope = BidNoticeBaseAmountScope.CLASSIFICATION,
                bidClassificationNo = bidClassificationNo,
            )
        }

        private const val MAX_BASE_AMOUNT_CLASSIFICATION_LENGTH = 20
    }
}
