package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQuery
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSectionResult
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 현재 구매품목 section을 조회하고 없는 공고를 기존 공고 조회 오류로 변환한다. */
@Service
@Transactional(readOnly = true)
class BidNoticePurchaseItemQueryService(
    private val queryPort: BidNoticePurchaseItemQueryPort,
) : BidNoticePurchaseItemQueryUseCase {
    override fun get(query: BidNoticePurchaseItemQuery): BidNoticePurchaseItemSectionResult =
        queryPort.find(query) ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}")
}
