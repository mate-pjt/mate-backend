package kr.co.mate.mate_api.application.service.bid.classification

import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 공통 catalog를 한 번 조회해 공고 section들이 공유할 분류 선택을 확정한다. */
@Component
class BidNoticeClassificationSelectionResolver(
    private val catalogQueryPort: BidNoticeClassificationCatalogQueryPort,
) {
    /** 공고와 optional 분류 query를 검증하고 immutable selection을 반환한다. */
    fun resolve(query: BidNoticeClassificationSelectionQuery): BidNoticeClassificationSelection {
        if (query.bidNoticeId <= 0) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        }
        val catalog =
            catalogQueryPort.findByBidNoticeId(query.bidNoticeId)
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}",
                )
        return BidNoticeClassificationSelectionPolicy.select(catalog, query.bidClsfcNo)
    }
}
