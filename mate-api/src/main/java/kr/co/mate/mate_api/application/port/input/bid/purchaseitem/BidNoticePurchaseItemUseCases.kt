package kr.co.mate.mate_api.application.port.input.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionState
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

/** 현재 수집 실행에서 구매품목을 모을 물품·용역 공고를 변경되지 않는 목록으로 확정한다. */
interface BidNoticePurchaseItemTargetSnapshotUseCase {
    /**
     * 기존 snapshot을 동일 run 안에 확정하며 bound는 원래 owner를 필수 검산한다.
     * @param collectionRunId 대상 run이다.
     * @param rangeOwnership 최초 claim의 처리권이며 unbound만 생략한다.
     * @return 실제 저장한 대상 수와 멱등 여부다.
     * @throws MateException 처리권·단계·공고 연결 오류는 transaction 전체 rollback한다.
     */
    fun create(
        collectionRunId: Long,
        rangeOwnership: NaraRangeWriteOwnership? = null,
    ): BidNoticePurchaseItemTargetSnapshotResult
}

data class BidNoticePurchaseItemTargetSnapshotResult(
    val collectionRunId: Long,
    val selectedTargetCount: Int,
    val goodsTargetCount: Int,
    val serviceTargetCount: Int,
    val duplicate: Boolean,
)

/** Airflow가 전달한 구매품목 원문 한 페이지를 처리 대기 기록과 함께 접수한다. */
fun interface BidNoticePurchaseItemSourcePayloadIngestionUseCase {
    /**
     * 원문과 관련 수신 상태를 같은 transaction에서 멱등 저장한다.
     * @param command bound 실행은 원래 rangeOwnership을 전달하며 기존 대상·수동·재확인 계약도 별도로 검산한다.
     * @return 원문·Job·단건 page의 실제 접수 결과이며 정규화 완료를 의미하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 현재 처리권·대상·멱등 내용 오류는 전체 rollback한다.
     */
    fun ingest(command: BidNoticePurchaseItemSourcePayloadIngestCommand): BidNoticePurchaseItemSourcePayloadIngestResult
}

data class BidNoticePurchaseItemSourcePayloadIngestCommand(
    val source: String,
    val operation: BidNoticePurchaseItemSourceOperation,
    val collectionMode: NaraCollectionMode,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val collectionRunId: Long,
    val collectionOperation: NaraCollectionRunOperation,
    val collectionTargetId: Long?,
    val targetPageCount: Int?,
    val manualCollectionRequestId: Long?,
    val manualProcessingToken: UUID?,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

data class BidNoticePurchaseItemSourcePayloadIngestResult(
    val sourcePayloadId: Long,
    val processingJobId: Long,
    val requestKey: String,
    val status: NaraSourcePayloadJobStatus,
    val duplicate: Boolean,
)

/** 나라장터 최종 호출 실패를 같은 요청이 다시 와도 한 번만 반영되도록 기록한다. */
fun interface BidNoticePurchaseItemCollectionFailureUseCase {
    /**
     * 해당 공고 대상의 최종 외부 호출 실패를 기록하며 다른 대상의 결과를 덮어쓰지 않는다.
     * @param command 실제 선택 대상과 안전한 오류 정보다. bound 실행은 원래 rangeOwnership를 함께 전달한다.
     * @return 같은 실패를 재전달하면 기존 결과와 duplicate=true를 반환한다.
     * @throws MateException 현재 처리권·선택 대상·멱등 내용 불일치는 transaction 전체를 rollback한다.
     */
    fun report(command: BidNoticePurchaseItemCollectionFailureCommand): BidNoticePurchaseItemCollectionFailureResult
}

data class BidNoticePurchaseItemCollectionFailureCommand(
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val directRequestKey: String,
    val errorCode: String,
    val errorMessage: String,
    val failedAt: OffsetDateTime,
    val manualCollectionRequestId: Long?,
    val manualProcessingToken: UUID?,
    val rangeOwnership: NaraRangeWriteOwnership? = null,
)

data class BidNoticePurchaseItemCollectionFailureResult(
    val collectionRunId: Long,
    val collectionTargetId: Long,
    val outcome: String,
    val duplicate: Boolean,
)

/** 수집 구간이 끝난 뒤에도 원문 결과가 없는 공고를 요청한 최대 건수까지 반환한다. */
fun interface BidNoticePurchaseItemUnresolvedTargetUseCase {
    fun find(
        collectionRunId: Long,
        limit: Int,
    ): BidNoticePurchaseItemUnresolvedTargetsResult
}

data class BidNoticePurchaseItemUnresolvedTargetsResult(
    val collectionRunId: Long,
    val limit: Int,
    val targets: List<BidNoticePurchaseItemUnresolvedTarget>,
)

data class BidNoticePurchaseItemUnresolvedTarget(
    val targetId: Long,
    val bidNoticeId: Long,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val businessType: BidType,
    val directRequestKey: String,
)

/** 사용자에게 공개된 공고의 현재 구매품목과 수집 상태를 페이지로 제공한다. */
fun interface BidNoticePurchaseItemQueryUseCase {
    /**
     * 사용자 공개가 확정된 물품·용역 공고의 현재 구매품목을 조회한다.
     *
     * @param query 공고 ID, 선택한 분류번호가 있다면 그 값, 0부터 시작하는 페이지 조건
     * @return 요청 분류 범위의 구매품목과 수집 상태 및 전체 항목 수
     * @throws MateException 공고가 없거나 삭제·미공개 상태이거나 선택 분류가 없는 경우
     */
    fun get(query: BidNoticePurchaseItemQuery): BidNoticePurchaseItemSectionResult
}

data class BidNoticePurchaseItemQuery(
    val bidNoticeId: Long,
    val page: Int,
    val size: Int,
    val bidClsfcNo: String? = null,
) {
    val offset: Int get() = page * size
}

data class BidNoticePurchaseItemSectionResult(
    val bidNoticeId: Long,
    val businessType: BidType,
    val status: BidNoticeEnrichmentStatus,
    val sourceVersionAt: OffsetDateTime?,
    val lastSuccessfulCollectedAt: OffsetDateTime?,
    val summary: Summary,
    val items: List<Item>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val sectionCollectionState: BidNoticeSectionCollectionState,
) {
    val totalPages: Int get() = if (totalElements == 0L) 0 else ((totalElements - 1) / size + 1).toInt()

    data class Summary(
        val itemCount: Long,
        val totalQuantity: BigDecimal?,
        val totalQuantityAvailability: BidNoticeValueAvailability,
        val totalAmount: BigDecimal?,
        val minUnitPrice: BigDecimal?,
        val maxUnitPrice: BigDecimal?,
        val totalAmountAvailability: BidNoticeValueAvailability,
        val unitPriceRangeAvailability: BidNoticeValueAvailability,
    )

    data class Item(
        val bidClsfcNo: String,
        val productSequenceNo: Int,
        val itemClassificationNo: String?,
        val itemClassificationName: String?,
        val detailedItemNo: String?,
        val detailedItemName: String?,
        val specification: String?,
        val specificationType: BidNoticePurchaseItemSpecificationType,
        val quantity: BigDecimal?,
        val unit: String?,
        val unitPrice: BigDecimal?,
        val deliveryDeadline: String?,
        val deliveryDays: Int?,
        val deliveryPlace: String?,
        val deliveryCondition: String?,
        val unitPriceAvailability: BidNoticeValueAvailability,
    )
}

/** 구매품목 원문 specification의 표시 가능 형태를 값과 분리해 설명한다. */
enum class BidNoticePurchaseItemSpecificationType {
    INLINE_TEXT,
    DOCUMENT_REFERENCE,
    SOURCE_NOT_PROVIDED,
}

internal fun BidNoticePurchaseItemSourcePayloadIngestCommand.queryType(): NaraBidNoticeQueryType =
    when (requestParams.path("inqryDiv").asText()) {
        "1" -> NaraBidNoticeQueryType.REGISTERED_AT
        "2" -> NaraBidNoticeQueryType.BID_NOTICE_NO
        else -> throw IllegalArgumentException("inqryDiv는 1 또는 2여야 합니다.")
    }
