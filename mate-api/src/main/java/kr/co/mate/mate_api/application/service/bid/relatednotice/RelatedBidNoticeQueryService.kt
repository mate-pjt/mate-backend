package kr.co.mate.mate_api.application.service.bid.relatednotice

import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQuery
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.relatednotice.RelatedBidNoticeResult
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQueryPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateSliceReadModel
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceStateReadModel
import kr.co.mate.mate_api.application.service.bid.BidNoticeDisplayMetadataPolicy
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionQuery
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelectionResolver
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 현재 공고의 선택 범위와 source facts로 관련 최근공고 exact-match Slice를 조합한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class RelatedBidNoticeQueryService(
    private val selectionResolver: BidNoticeClassificationSelectionResolver,
    private val sourceFactsPort: RelatedBidNoticeSourceFactsPort,
    private val candidateQueryPort: RelatedBidNoticeCandidateQueryPort,
    private val clock: Clock,
) : RelatedBidNoticeQueryUseCase {
    /** source 종료 정책과 relation fallback을 적용한 뒤 DB가 선별한 target Slice를 반환한다. */
    override fun get(query: RelatedBidNoticeQuery): RelatedBidNoticeResult {
        validate(query)
        val sourceState =
            sourceFactsPort.findState(query.bidNoticeId)
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}",
                )
        if (sourceState.deletedAt != null) return emptyResult(query)

        val selection =
            selectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.bidNoticeId, query.bidClsfcNo),
            )
        validateIdentity(sourceState, selection)
        val requestedAt = OffsetDateTime.now(clock)
        if (sourceState.isEndedAt(requestedAt)) return emptyResult(query)

        val sourceFacts =
            sourceFactsPort.findMatchFacts(
                RelatedBidNoticeSourceFactsQuery(
                    bidNoticeId = selection.bidNoticeId,
                    bidType = selection.businessType,
                    selectedBidClsfcNo = selection.selectedBidClsfcNo(),
                ),
            )
        val decision =
            RelatedBidNoticeRelationPolicy.decide(selection.businessType, sourceFacts)
                ?: return emptyResult(query)
        val slice =
            candidateQueryPort.findSlice(
                RelatedBidNoticeCandidateQuery(
                    sourceBidNoticeId = selection.bidNoticeId,
                    bidType = selection.businessType,
                    criterion = decision.criterion,
                    requestedAt = requestedAt,
                    page = query.page,
                    size = query.size,
                ),
            )
        return RelatedBidNoticeResult(
            relationType = decision.relationType,
            items = slice.items.map(::toResultItem),
            page = query.page,
            size = query.size,
            hasNext = slice.hasNext,
        )
    }

    /** 구매품목 source 범위가 지원하는 all/selected classification을 persistence query로 바꾼다. */
    private fun BidNoticeClassificationSelection.selectedBidClsfcNo(): String? =
        when (this) {
            is BidNoticeClassificationSelection.Notice -> null
            is BidNoticeClassificationSelection.AllClassifications -> null
            is BidNoticeClassificationSelection.SelectedClassification -> classification.bidClsfcNo
        }

    /** missing과 구분해 삭제·취소·마감된 source가 정상적인 빈 Slice가 되도록 판정한다. */
    private fun RelatedBidNoticeSourceStateReadModel.isEndedAt(requestedAt: OffsetDateTime): Boolean =
        status == BidNoticeStatus.CANCELLED || (bidEndAt != null && !bidEndAt.isAfter(requestedAt))

    /** lifecycle 조회와 기존 분류 resolver가 같은 공고 snapshot을 가리키는지 검산한다. */
    private fun validateIdentity(
        sourceState: RelatedBidNoticeSourceStateReadModel,
        selection: BidNoticeClassificationSelection,
    ) {
        if (sourceState.bidNoticeId != selection.bidNoticeId || sourceState.bidType != selection.businessType) {
            throw MateException(
                GlobalErrorCode.INTERNAL_SERVER_ERROR,
                "관련 공고 source 상태와 분류 선택 identity가 일치하지 않습니다. id=${sourceState.bidNoticeId}",
            )
        }
    }

    /** jOOQ offset에 안전한 기존 공개 목록 범위로 application query를 제한한다. */
    private fun validate(query: RelatedBidNoticeQuery) {
        if (
            query.bidNoticeId <= 0L ||
            query.page < 0 ||
            query.size !in 1..RelatedBidNoticeQuery.MAX_SIZE ||
            query.page.toLong() * query.size.toLong() > Int.MAX_VALUE
        ) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "관련 공고 조회 page, size 또는 공고 ID가 올바르지 않습니다.")
        }
    }

    private fun emptyResult(query: RelatedBidNoticeQuery) =
        RelatedBidNoticeResult(
            relationType = null,
            items = emptyList(),
            page = query.page,
            size = query.size,
            hasNext = false,
        )

    /** persistence 카드 사실을 application의 시간대와 금액 값 객체로 변환한다. */
    private fun toResultItem(item: RelatedBidNoticeCandidateSliceReadModel.Item): RelatedBidNoticeResult.Item {
        val estimatedPrice = item.estimatedPrice?.let(Money::wons)
        val vatAmount = item.vatAmount?.let(Money::wons)
        return RelatedBidNoticeResult.Item(
            bidNoticeId = item.bidNoticeId,
            bidClsfcNo = item.bidClsfcNo,
            knownClassificationCount = item.knownClassificationCount,
            noticeName = item.noticeName,
            bidType = item.bidType,
            participationRegionDisplayName = item.participationRegionDisplayName,
            noticePublishedAt = item.noticePublishedAt?.atZoneSameInstant(clock.zone)?.toLocalDateTime(),
            projectAmount = BidNoticeDisplayMetadataPolicy.projectAmount(estimatedPrice, vatAmount),
            projectAmountAvailability = BidNoticeDisplayMetadataPolicy.projectAmountAvailability(estimatedPrice, vatAmount),
        )
    }
}
