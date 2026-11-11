package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANTS
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 결과 목록에서 각 표시 행에 연결할 가장 최근 재입찰 회차를 고른다. */
@Component
class PublicBidNoticeLatestResultRowSource internal constructor(
    private val dsl: DSLContext,
) {
    /** 공사는 공고 한 행, 물품·용역은 분류별 한 행이 되도록 최근 결과를 접는다. */
    internal fun create(): PublicBidNoticeLatestResultRows {
        val displayRowKey =
            DSL.coalesce(
                DSL
                    .case_()
                    .`when`(
                        BID_NOTICES.BID_TYPE.eq(DSL.inline(BidType.CONSTRUCTION.name)),
                        DSL.inline(NOTICE_ROW_KEY),
                    ).otherwise(BID_NOTICE_RESULTS.BID_CLSFC_NO),
                DSL.inline(NOTICE_ROW_KEY),
            )
        // 상세 조회와 동일하게 원천 순서와 ID로 동점 1순위를 한 행으로 접는다.
        val participants = BID_NOTICE_RESULT_PARTICIPANTS
        val firstPlace =
            dsl
                .select(participants.BID_RESULT_ID, participants.ID, participants.PARTICIPANT_NAME, participants.BID_RATE)
                .distinctOn(participants.BID_RESULT_ID)
                .from(participants)
                .where(participants.DELETED_AT.isNull.and(participants.OPENING_RANK.eq("1")))
                .orderBy(participants.BID_RESULT_ID, participants.SOURCE_ROW_ORDER, participants.ID)
                .asTable("opening_first_place")
        val firstResultId = requireNotNull(firstPlace.field(participants.BID_RESULT_ID))
        val firstId = requireNotNull(firstPlace.field(participants.ID))
        val firstName = requireNotNull(firstPlace.field(participants.PARTICIPANT_NAME))
        val firstRate = requireNotNull(firstPlace.field(participants.BID_RATE))
        val table =
            dsl
                .select(
                    BID_NOTICE_RESULTS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                    displayRowKey.`as`(DISPLAY_ROW_KEY),
                    BID_NOTICE_RESULTS.ID.`as`(BID_RESULT_ID),
                    BID_NOTICE_RESULTS.RBID_NO.`as`(REBID_NO),
                    BID_NOTICE_RESULTS.RESULT_STATUS.`as`(RESULT_STATUS),
                    BID_NOTICE_RESULTS.PLANNED_OPEN_AT.`as`(PLANNED_OPEN_AT),
                    BID_NOTICE_RESULTS.ACTUAL_OPEN_AT.`as`(ACTUAL_OPEN_AT),
                    BID_NOTICE_RESULTS.PARTICIPANT_COUNT.`as`(PARTICIPANT_COUNT),
                    BID_NOTICE_RESULTS.WINNER_NAME.`as`(WINNER_NAME),
                    BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT.`as`(SUCCESSFUL_BID_AMOUNT),
                    BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE.`as`(SUCCESSFUL_BID_RATE),
                    firstId.`as`("first_place_id"),
                    firstName.`as`("first_place_name"),
                    firstRate.`as`("first_place_rate"),
                ).distinctOn(BID_NOTICE_RESULTS.BID_NOTICE_ID, displayRowKey)
                .from(BID_NOTICE_RESULTS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                .leftJoin(firstPlace)
                .on(firstResultId.eq(BID_NOTICE_RESULTS.ID))
                .where(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .and(BID_NOTICES.DELETED_AT.isNull)
                // 가장 최근 회차가 아직 미발표이면 과거 결과를 대신 노출하지 않도록 상태 필터는 바깥 query에서 적용한다.
                .orderBy(
                    BID_NOTICE_RESULTS.BID_NOTICE_ID.asc(),
                    displayRowKey.asc(),
                    BID_NOTICE_RESULTS.RBID_NO.desc(),
                    BID_NOTICE_RESULTS.ID.desc(),
                ).asTable(TABLE_NAME)
        return PublicBidNoticeLatestResultRows(
            table = table,
            bidNoticeId = requiredField(table, BID_NOTICE_ID, Long::class.java),
            displayRowKey = requiredField(table, DISPLAY_ROW_KEY, String::class.java),
            bidResultId = requiredField(table, BID_RESULT_ID, Long::class.java),
            rebidNo = requiredField(table, REBID_NO, String::class.java),
            status = requiredField(table, RESULT_STATUS, String::class.java),
            plannedOpenAt = nullableField(table, PLANNED_OPEN_AT, OffsetDateTime::class.java),
            actualOpenAt = nullableField(table, ACTUAL_OPEN_AT, OffsetDateTime::class.java),
            participantCount = nullableField(table, PARTICIPANT_COUNT, Int::class.java),
            winnerName = nullableField(table, WINNER_NAME, String::class.java),
            successfulBidAmount = nullableField(table, SUCCESSFUL_BID_AMOUNT, BigDecimal::class.java),
            successfulBidRate = nullableField(table, SUCCESSFUL_BID_RATE, BigDecimal::class.java),
            firstPlaceId = nullableField(table, "first_place_id", Long::class.java),
            firstPlaceName = nullableField(table, "first_place_name", String::class.java),
            firstPlaceRate = nullableField(table, "first_place_rate", BigDecimal::class.java),
        )
    }

    private fun <T : Any> requiredField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T> = requireNotNull(table.field(name, type)) { "결과 행 조회 필드가 없습니다. field=$name" }

    private fun <T : Any> nullableField(
        table: Table<out Record>,
        name: String,
        type: Class<T>,
    ): Field<T?> = requireNotNull(table.field(name, type)) { "결과 행 조회 필드가 없습니다. field=$name" }

    companion object {
        const val NOTICE_ROW_KEY = "NOTICE"
        private const val TABLE_NAME = "public_bid_notice_latest_result_rows"
        private const val BID_NOTICE_ID = "bid_notice_id"
        private const val DISPLAY_ROW_KEY = "display_row_key"
        private const val BID_RESULT_ID = "bid_result_id"
        private const val REBID_NO = "rebid_no"
        private const val RESULT_STATUS = "result_status"
        private const val PLANNED_OPEN_AT = "planned_open_at"
        private const val ACTUAL_OPEN_AT = "actual_open_at"
        private const val PARTICIPANT_COUNT = "participant_count"
        private const val WINNER_NAME = "winner_name"
        private const val SUCCESSFUL_BID_AMOUNT = "successful_bid_amount"
        private const val SUCCESSFUL_BID_RATE = "successful_bid_rate"
    }
}

/** RESULT 목록의 count와 page가 함께 쓰는 최신 결과 필드다. */
internal data class PublicBidNoticeLatestResultRows(
    val table: Table<out Record>,
    val bidNoticeId: Field<Long>,
    val displayRowKey: Field<String>,
    val bidResultId: Field<Long>,
    val rebidNo: Field<String>,
    val status: Field<String>,
    val plannedOpenAt: Field<OffsetDateTime?>,
    val actualOpenAt: Field<OffsetDateTime?>,
    val participantCount: Field<Int?>,
    val winnerName: Field<String?>,
    val successfulBidAmount: Field<BigDecimal?>,
    val successfulBidRate: Field<BigDecimal?>,
    val firstPlaceId: Field<Long?>,
    val firstPlaceName: Field<String?>,
    val firstPlaceRate: Field<BigDecimal?>,
) {
    val openAt: Field<OffsetDateTime?> = DSL.coalesce(actualOpenAt, plannedOpenAt, BID_NOTICES.OPEN_DATE)
}
