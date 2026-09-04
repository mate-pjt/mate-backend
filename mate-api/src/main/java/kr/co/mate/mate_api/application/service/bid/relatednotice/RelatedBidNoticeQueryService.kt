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
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 기준 공고의 선택 범위와 공식 업종·품목으로 현재 참여 가능한 관련 공고 목록을 조합한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class RelatedBidNoticeQueryService(
    private val selectionResolver: BidNoticeClassificationSelectionResolver,
    private val sourceFactsPort: RelatedBidNoticeSourceFactsPort,
    private val candidateQueryPort: RelatedBidNoticeCandidateQueryPort,
    private val clock: Clock,
) : RelatedBidNoticeQueryUseCase {
    override fun get(query: RelatedBidNoticeQuery): RelatedBidNoticeResult {
        // 요청값과 사용자 공개를 먼저 확인해 미공개·삭제된 기준 공고의 상태나 비교값을 읽지 않는다.
        validate(query)
        val selection =
            selectionResolver.resolve(
                BidNoticeClassificationSelectionQuery(query.bidNoticeId, query.bidClsfcNo),
            )
        val sourceState =
            sourceFactsPort.findState(query.bidNoticeId)
                ?: throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}",
                )
        if (sourceState.deletedAt != null) {
            throw MateException(
                GlobalErrorCode.RESOURCE_NOT_FOUND,
                "입찰공고를 찾을 수 없습니다. id=${query.bidNoticeId}",
            )
        }

        // 별도로 읽은 원본 공고 상태가 앞에서 공개 대상으로 확인한 공고와 같은지 다시 확인한다.
        validateIdentity(sourceState, selection)
        val requestedAt = OffsetDateTime.now(clock)

        // 공식 업종·품목을 읽어 이번 조회에서 사용할 한 종류의 비교 기준을 결정한다.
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

        // 현재 시각을 전달해 아직 참여 가능한 공고만 최신 상태로 조회한다.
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

    /** 하나의 분류를 선택하면 그 번호를, 공고 전체나 전체 분류를 선택하면 모든 품목을 뜻하는 null을 반환한다. */
    private fun BidNoticeClassificationSelection.selectedBidClsfcNo(): String? =
        when (this) {
            is BidNoticeClassificationSelection.Notice -> null
            is BidNoticeClassificationSelection.AllClassifications -> null
            is BidNoticeClassificationSelection.SelectedClassification -> classification.bidClsfcNo
        }

    /** 저장 상태와 분류 선택이 같은 공고·업무 유형을 가리키는지 확인해 서로 다른 조회 결과가 섞이지 않게 한다. */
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

    /** 공고 ID와 0부터 시작하는 페이지, 1~100개의 목록 크기, DB가 처리할 수 있는 조회 범위를 검사한다. */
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

    /** 저장된 시각을 서비스 시간대로 맞추고 추정가격·부가세를 상세 화면과 같은 사업금액으로 계산한다. */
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
