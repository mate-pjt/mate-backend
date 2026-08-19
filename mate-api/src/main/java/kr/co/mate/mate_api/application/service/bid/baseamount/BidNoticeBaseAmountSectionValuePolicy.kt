package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountSectionReadModel
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountIdentity
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 활성 공식 값의 scope/분류 identity와 공고 유형별 불변식을 검산한다. */
internal object BidNoticeBaseAmountSectionValuePolicy {
    /** raw 공식 값을 검증된 identity map으로 바꾸고 중복 및 scope 혼합을 거부한다. */
    fun index(
        businessType: BidType,
        state: BidNoticeBaseAmountCollectionState,
        values: List<BidNoticeBaseAmountSectionReadModel.Value>,
    ): Map<BidNoticeBaseAmountSectionValueKey, BidNoticeBaseAmountSectionReadModel.Value> {
        val indexed = LinkedHashMap<BidNoticeBaseAmountSectionValueKey, BidNoticeBaseAmountSectionReadModel.Value>()
        values.forEach { value ->
            val identity = value.identity()
            validateScope(businessType, identity.scope)
            val key = BidNoticeBaseAmountSectionValueKey(identity.scope, identity.bidClassificationNo)
            if (indexed.put(key, value) != null) {
                consistencyError("활성 기초금액 identity가 중복됐습니다. identity=$identity")
            }
        }
        validatePublicationState(state.publicationStatus, indexed.isNotEmpty())
        return indexed
    }

    private fun BidNoticeBaseAmountSectionReadModel.Value.identity(): BidNoticeBaseAmountIdentity =
        when (scope) {
            BidNoticeBaseAmountScope.NOTICE.name -> {
                if (bidClsfcNo != null) consistencyError("NOTICE 기초금액에 분류번호가 존재합니다.")
                BidNoticeBaseAmountIdentity.notice()
            }
            BidNoticeBaseAmountScope.CLASSIFICATION.name -> {
                val classificationNo = bidClsfcNo ?: consistencyError("CLASSIFICATION 기초금액에 분류번호가 없습니다.")
                BidNoticeBaseAmountIdentity.classification(classificationNo)
            }
            else -> consistencyError("기초금액 scope가 올바르지 않습니다. scope=$scope")
        }

    private fun validateScope(
        businessType: BidType,
        scope: BidNoticeBaseAmountScope,
    ) {
        val expected =
            if (businessType == BidType.CONSTRUCTION) {
                BidNoticeBaseAmountScope.NOTICE
            } else {
                BidNoticeBaseAmountScope.CLASSIFICATION
            }
        if (scope != expected) {
            consistencyError("공고 유형과 활성 기초금액 scope가 일치하지 않습니다. businessType=$businessType, scope=$scope")
        }
    }

    private fun validatePublicationState(
        status: BidNoticeBaseAmountPublicationStatus,
        hasValues: Boolean,
    ) {
        if (status == BidNoticeBaseAmountPublicationStatus.PUBLISHED && !hasValues) {
            consistencyError("공개된 기초금액 state에 활성 공식 값이 없습니다.")
        }
        if (status != BidNoticeBaseAmountPublicationStatus.PUBLISHED && hasValues) {
            consistencyError("미공개 기초금액 state에 활성 공식 값이 존재합니다.")
        }
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

/** 검증된 공식 값 lookup에 사용하며 값이 없는 catalog 분류의 길이를 제한하지 않는다. */
internal data class BidNoticeBaseAmountSectionValueKey(
    val scope: BidNoticeBaseAmountScope,
    val bidClsfcNo: String?,
) {
    companion object {
        fun notice() = BidNoticeBaseAmountSectionValueKey(BidNoticeBaseAmountScope.NOTICE, null)

        fun classification(bidClsfcNo: String) = BidNoticeBaseAmountSectionValueKey(BidNoticeBaseAmountScope.CLASSIFICATION, bidClsfcNo)
    }
}
