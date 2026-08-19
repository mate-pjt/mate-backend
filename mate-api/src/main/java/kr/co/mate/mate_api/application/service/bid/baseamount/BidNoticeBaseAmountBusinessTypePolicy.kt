package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 기초금액 접수와 실패 보고가 공유하는 업무 유형 및 대상 유형 정합성 정책이다. */
@Component
class BidNoticeBaseAmountBusinessTypePolicy {
    /** BASE_AMOUNT는 세 업무 유형을 허용하고 A_VALUE는 공사만 허용한다. */
    fun validateAllowed(
        targetType: BidNoticeBaseAmountCollectionTargetType,
        businessType: BidType,
    ) {
        if (targetType == BidNoticeBaseAmountCollectionTargetType.A_VALUE && businessType != BidType.CONSTRUCTION) {
            throw MateException(
                GlobalErrorCode.INVALID_INPUT_VALUE,
                "A_VALUE는 공사 업무 유형에서만 수집할 수 있습니다. businessType=$businessType",
            )
        }
    }

    /** 잠근 저장 계약과 요청 업무 유형이 다르면 내부 정합성 오류로 중단한다. */
    fun requireSame(
        stored: BidType,
        requested: BidType,
        context: String,
    ) {
        if (stored != requested) {
            throw MateException(
                GlobalErrorCode.INTERNAL_SERVER_ERROR,
                "$context 업무 유형이 일치하지 않습니다. stored=$stored, requested=$requested",
            )
        }
    }
}
