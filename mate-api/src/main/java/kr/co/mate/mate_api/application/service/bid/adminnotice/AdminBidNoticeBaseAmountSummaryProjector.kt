package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeBaseAmountSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryFacts
import kr.co.mate.mate_api.application.service.bid.baseamount.BidNoticeBaseAmountAvailabilityPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 관리자 목록의 공고별 기초금액 facts를 동일 구조의 표시 summary로 투영한다. */
@Component
class AdminBidNoticeBaseAmountSummaryProjector {
    /** 공사와 물품·용역을 같은 필드 구조로 유지하며 scope와 catalog availability만 업무 유형별로 결정한다. */
    fun project(facts: AdminBidNoticeBaseAmountSummaryFacts): AdminBidNoticeBaseAmountSummaryResult {
        validate(facts)
        val construction = facts.bidType == BidType.CONSTRUCTION
        return AdminBidNoticeBaseAmountSummaryResult(
            scope = if (construction) BidNoticeBaseAmountScope.NOTICE else BidNoticeBaseAmountScope.CLASSIFICATION,
            knownClassificationCount = facts.knownClassificationCount,
            providedValueCount = facts.providedValueCount,
            minBaseAmount = facts.minBaseAmount,
            maxBaseAmount = facts.maxBaseAmount,
            singleBaseAmount = facts.minBaseAmount.takeIf { facts.providedValueCount == 1 },
            lastCompleteSnapshotAt = facts.lastCompleteSnapshotAt,
            classificationCatalogAvailability =
                if (construction) {
                    BidNoticeValueAvailability.NOT_APPLICABLE
                } else {
                    BidNoticeBaseAmountAvailabilityPolicy.catalog(
                        facts.knownClassificationCount > 0,
                        facts.lastCompleteSnapshotAt,
                    )
                },
        )
    }

    private fun validate(facts: AdminBidNoticeBaseAmountSummaryFacts) {
        if (facts.bidType == BidType.CONSTRUCTION && facts.knownClassificationCount != 0) {
            consistencyError("공사 관리자 summary에 분류 catalog가 있습니다. bidNoticeId=${facts.bidNoticeId}")
        }
        if (facts.providedValueCount == 0 && (facts.minBaseAmount != null || facts.maxBaseAmount != null)) {
            consistencyError("값이 없는 관리자 summary에 기초금액 범위가 있습니다. bidNoticeId=${facts.bidNoticeId}")
        }
        if (facts.providedValueCount > 0 && (facts.minBaseAmount == null || facts.maxBaseAmount == null)) {
            consistencyError("값이 있는 관리자 summary의 기초금액 범위가 없습니다. bidNoticeId=${facts.bidNoticeId}")
        }
        // 소수 기초금액은 자릿수만 다를 수 있어 숫자 크기로 비교한다. 위 검사로 값이 있으면 min/max는 null이 아니다.
        if (facts.providedValueCount == 1 && checkNotNull(facts.minBaseAmount).compareTo(checkNotNull(facts.maxBaseAmount)) != 0) {
            consistencyError("단일 관리자 기초금액 summary의 min/max가 다릅니다. bidNoticeId=${facts.bidNoticeId}")
        }
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
