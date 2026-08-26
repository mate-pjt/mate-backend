package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDisplayFactsReadModel
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 공개 분류 행에 마지막 정상 표시값과 현재 섹션별 수집 상태를 함께 붙인다. */
@Component
class PublicBidNoticeListRowProjector {
    fun project(
        page: PublicBidNoticeListRowPageReadModel,
        factsByNoticeId: Map<Long, BidNoticeDisplayFactsReadModel>,
    ): BidNoticeListResult {
        val base = page.toListResult()
        val items =
            base.items.zip(page.items).map { (result, readModel) ->
                val notice = readModel.notice
                val facts =
                    factsByNoticeId[notice.id]
                        ?: throw MateException(
                            GlobalErrorCode.INTERNAL_SERVER_ERROR,
                            "공고 목록 수집 상태가 없습니다. id=${notice.id}",
                        )
                result.copy(
                    baseAmountCollectionState =
                        BidNoticeSectionCollectionPolicy.project(facts.baseAmountCollectionFacts),
                    participationRegionStatus = notice.participationRegionPublishedStatus,
                    participationRegionCount = notice.participationRegions.size,
                    participationRegionCollectionState =
                        BidNoticeSectionCollectionPolicy.projectEnrichment(facts.participationRegionCollectionFacts),
                    licenseLimitStatus = notice.licenseLimitPublishedStatus,
                    licenseLimitCollectionState =
                        BidNoticeSectionCollectionPolicy.projectEnrichment(facts.licenseLimitCollectionFacts),
                )
            }
        return base.copy(items = items)
    }
}
