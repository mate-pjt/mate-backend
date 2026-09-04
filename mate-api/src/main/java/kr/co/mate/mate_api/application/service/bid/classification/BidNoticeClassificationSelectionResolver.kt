package kr.co.mate.mate_api.application.service.bid.classification

import kr.co.mate.mate_api.application.port.out.bid.classification.BidNoticeClassificationCatalogQueryPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 사용자용 공고 상세 영역들이 같은 공개 여부와 분류 선택 규칙을 사용하게 한다. */
@Component
class BidNoticeClassificationSelectionResolver(
    private val catalogQueryPort: BidNoticeClassificationCatalogQueryPort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) {
    /**
     * 공고가 사용자에게 공개됐는지와 요청한 분류번호가 해당 공고에 속하는지 확인한 뒤 선택 결과를 반환한다.
     *
     * 이 규칙은 사용자용 상세·기초금액·구매품목·개찰결과·관련공고 조회에서만 사용한다.
     * 분류 정보를 읽기 전에 공개 여부를 확인해, 공개 전 공고가 존재하는지 다른 오류를 통해 알아내지 못하게 한다.
     *
     * @param query 조회할 공고 ID와, 물품·용역 공고에서 선택한 분류번호가 있다면 그 값
     * @return 공개 공고의 업무 유형과 검증된 분류 선택
     * @throws MateException ID가 올바르지 않거나 공고가 공개되지 않았거나 선택 분류가 없는 경우
     */
    fun resolve(query: BidNoticeClassificationSelectionQuery): BidNoticeClassificationSelection {
        validateBidNoticeId(query.bidNoticeId)
        publicationGuard.requirePublished(query.bidNoticeId)
        return select(query)
    }

    /**
     * 관리자 화면에서 요청한 분류번호가 해당 공고에 속하는지 확인한 뒤 선택 결과를 반환한다.
     *
     * 관리자는 공개 준비 상태를 확인해야 하므로 사용자 공개 여부는 검사하지 않는다.
     *
     * @param query 조회할 공고 ID와, 물품·용역 공고에서 선택한 분류번호가 있다면 그 값
     * @return 삭제되지 않은 공고의 업무 유형과 검증된 분류 선택
     * @throws MateException ID가 올바르지 않거나 공고 또는 선택 분류가 없는 경우
     */
    fun resolveForAdmin(query: BidNoticeClassificationSelectionQuery): BidNoticeClassificationSelection {
        validateBidNoticeId(query.bidNoticeId)
        return select(query)
    }

    /** 공고 ID가 저장소 조회에 사용할 수 있는 양수인지 확인한다. */
    private fun validateBidNoticeId(bidNoticeId: Long) {
        if (bidNoticeId <= 0) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID는 양수여야 합니다.")
        }
    }

    /** 삭제되지 않은 공고의 분류 목록에서 요청한 분류를 선택한다. */
    private fun select(query: BidNoticeClassificationSelectionQuery): BidNoticeClassificationSelection {
        val catalog =
            catalogQueryPort.findByBidNoticeId(query.bidNoticeId)
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}",
                )
        return BidNoticeClassificationSelectionPolicy.select(catalog, query.bidClsfcNo)
    }
}
