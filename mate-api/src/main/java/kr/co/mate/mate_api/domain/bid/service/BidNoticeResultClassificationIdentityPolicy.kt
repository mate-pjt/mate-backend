package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType

/** 공사 원천 결과 key와 물품·용역 catalog 분류 identity의 서로 다른 저장 계약을 검증한다. */
object BidNoticeResultClassificationIdentityPolicy {
    /** 공사는 원천의 trim된 1..5자 key를, 물품·용역은 0 또는 선행 0 없는 양의 canonical 분류번호를 허용한다. */
    fun isValid(
        businessType: BidType,
        identity: String?,
    ): Boolean =
        when (businessType) {
            BidType.CONSTRUCTION ->
                identity != null &&
                    identity.length in 1..CONSTRUCTION_MAX_LENGTH &&
                    identity.isNotBlank() &&
                    identity == identity.trim()
            BidType.GOODS,
            BidType.SERVICE,
            -> identity != null && BidNoticeClassificationIdentityPolicy.isCanonical(identity)
        }

    private const val CONSTRUCTION_MAX_LENGTH = 5
}
