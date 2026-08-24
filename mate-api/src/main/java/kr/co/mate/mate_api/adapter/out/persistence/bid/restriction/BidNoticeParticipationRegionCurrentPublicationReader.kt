package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.REGIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 공고별 마지막 정상 지역 publication과 표시 item을 한 batch로 읽는다. */
@Repository
class BidNoticeParticipationRegionCurrentPublicationReader(
    private val dsl: DSLContext,
) {
    fun findByBidNoticeIds(bidNoticeIds: Collection<Long>): Map<Long, BidNoticeParticipationRegionPublicationReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val rows =
            dsl
                .select(
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID,
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME,
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID,
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.PUBLISHED_AT,
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.ID,
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.RAW_REGION_NAME,
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.NORMALIZED_REGION_NAME,
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.MAPPING_STATUS,
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.DISPLAY_ORDER,
                    REGIONS.FULL_NAME,
                ).from(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS)
                .leftJoin(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS)
                .on(
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.BID_NOTICE_ID
                        .eq(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID),
                ).leftJoin(REGIONS)
                .on(
                    REGIONS.ID
                        .eq(BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.REGION_ID)
                        .and(REGIONS.DELETED_AT.isNull),
                ).where(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID.`in`(bidNoticeIds))
                .orderBy(
                    BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID.asc(),
                    BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.DISPLAY_ORDER.asc().nullsLast(),
                ).fetchGroups(BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.BID_NOTICE_ID)

        return rows
            .map { (nullableBidNoticeId, records) ->
                val bidNoticeId = required(nullableBidNoticeId, "지역 publication 공고 ID가 없습니다.")
                val first = records.first()
                val outcome =
                    parseOutcome(required(first[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.OUTCOME], "지역 publication outcome이 없습니다."))
                val items =
                    records.mapNotNull { record ->
                        record[BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.ID] ?: return@mapNotNull null
                        val rawName =
                            required(
                                record[BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.RAW_REGION_NAME],
                                "지역 current item 원문명이 없습니다.",
                            )
                        BidNoticeParticipationRegionReadModel(
                            name =
                                record[REGIONS.FULL_NAME]
                                    ?: record[BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.NORMALIZED_REGION_NAME]
                                    ?: rawName,
                            rawRegionName = rawName,
                            mappingStatus =
                                parseMappingStatus(
                                    required(
                                        record[BID_NOTICE_PARTICIPATION_REGION_CURRENT_ITEMS.MAPPING_STATUS],
                                        "지역 current item 매핑 상태가 없습니다.",
                                    ),
                                ),
                        )
                    }
                require(outcome != BidNoticeEnrichmentStatus.HAS_ROWS || items.isNotEmpty()) {
                    "HAS_ROWS 지역 publication에는 current item이 필요합니다. bidNoticeId=$bidNoticeId"
                }
                require(outcome != BidNoticeEnrichmentStatus.NO_ROWS || items.isEmpty()) {
                    "NO_ROWS 지역 publication에는 current item이 없어야 합니다. bidNoticeId=$bidNoticeId"
                }
                BidNoticeParticipationRegionPublicationReadModel(
                    bidNoticeId = bidNoticeId,
                    outcome = outcome,
                    collectionRunId =
                        required(
                            first[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.COLLECTION_RUN_ID],
                            "지역 publication run ID가 없습니다.",
                        ),
                    publishedAt =
                        required(
                            first[BID_NOTICE_PARTICIPATION_REGION_PUBLICATIONS.PUBLISHED_AT],
                            "지역 publication 시각이 없습니다.",
                        ),
                    items = items,
                )
            }.associateBy(BidNoticeParticipationRegionPublicationReadModel::bidNoticeId)
    }

    private fun parseOutcome(value: String): BidNoticeEnrichmentStatus =
        runCatching { BidNoticeEnrichmentStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 지역 publication outcome입니다. outcome=$value") }
            .also {
                require(it == BidNoticeEnrichmentStatus.HAS_ROWS || it == BidNoticeEnrichmentStatus.NO_ROWS) {
                    "지역 publication outcome은 HAS_ROWS 또는 NO_ROWS여야 합니다."
                }
            }

    private fun parseMappingStatus(value: String): BidNoticeParticipationRegionMappingStatus =
        runCatching { BidNoticeParticipationRegionMappingStatus.valueOf(value) }
            .getOrElse { persistenceError("지원하지 않는 지역 current item 매핑 상태입니다. status=$value") }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class BidNoticeParticipationRegionPublicationReadModel(
    val bidNoticeId: Long,
    val outcome: BidNoticeEnrichmentStatus,
    val collectionRunId: Long,
    val publishedAt: OffsetDateTime,
    val items: List<BidNoticeParticipationRegionReadModel>,
)

/** 목록·상세·추천 카드가 같은 최종 정상 publication을 같은 문구로 표시하게 한다. */
internal fun BidNoticeParticipationRegionPublicationReadModel?.toParticipationRegionDisplayName(): String? =
    when {
        this == null -> null
        outcome == BidNoticeEnrichmentStatus.NO_ROWS -> "지역 제한 없음"
        items.size == 1 -> items.first().name
        items.size > 1 -> "${items.first().name} 외 ${items.size - 1}개"
        else -> null
    }
