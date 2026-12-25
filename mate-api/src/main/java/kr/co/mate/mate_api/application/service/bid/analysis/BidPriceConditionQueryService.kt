package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidPriceConditionResult
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 공개된 공고 하나의 투찰금액 계산 조건을 알려 준다. */
@Service
class BidPriceConditionQueryService(
    private val reader: BidPriceConditionReader,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidPriceConditionQueryUseCase {
    /** A값과 기초금액을 따로 읽는 사이에 새로 수집한 값이 섞이지 않도록 한 시점의 자료만 본다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getConditions(bidNoticeId: Long): BidPriceConditionResult {
        if (bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        publicationGuard.requirePublished(bidNoticeId)
        return reader.findAll(listOf(bidNoticeId))[bidNoticeId]?.result
            ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=$bidNoticeId")
    }
}
