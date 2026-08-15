package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQuery
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitResult
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReadModel
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 공개 공고별 시공능력 제한 query를 검증하고 persistence read model을 API result로 변환한다. */
@Service
@Transactional(readOnly = true)
class BidNoticeConstructionCapabilityLimitQueryService(
    private val queryPort: BidNoticeConstructionCapabilityLimitQueryPort,
) : BidNoticeConstructionCapabilityLimitQueryUseCase {
    override fun get(query: BidNoticeConstructionCapabilityLimitQuery): BidNoticeConstructionCapabilityLimitResult {
        if (query.bidNoticeId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        val readModel =
            queryPort.findByBidNoticeId(query.bidNoticeId)
                ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}")
        return BidNoticeConstructionCapabilityLimitResult(
            bidNoticeId = readModel.bidNoticeId,
            limits = readModel.limits.map { it.toResult() },
        )
    }

    private fun BidNoticeConstructionCapabilityLimitReadModel.Item.toResult() =
        BidNoticeConstructionCapabilityLimitResult.Item(
            groupNo = groupNo,
            sequenceNo = sequenceNo,
            rawIndustryName = rawIndustryName,
            rawIndustryCode = rawIndustryCode,
            requiredAmountKrw = requiredAmountKrw,
            mappingStatus = mappingStatus,
            matchedIndustry =
                matchedIndustryId?.let { id ->
                    BidNoticeConstructionCapabilityLimitResult.MatchedIndustry(
                        id = id,
                        code = requiredNotNull(matchedIndustryCode),
                        name = requiredNotNull(matchedIndustryName),
                    )
                },
            displaySubcategoryName = displaySubcategoryName,
        )

    private fun <T : Any> requiredNotNull(value: T?): T =
        value ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "시공능력 제한 업종 표시값이 올바르지 않습니다.")
}
