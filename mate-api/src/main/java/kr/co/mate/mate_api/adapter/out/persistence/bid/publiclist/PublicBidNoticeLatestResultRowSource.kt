package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_RESULT_PARTICIPANTS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.Select
import org.jooq.SelectSelectStep
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 결과 목록에서 각 표시 행에 연결할 가장 최근 재입찰 회차를 고르고, 고른 결과에 표시할 값을 읽는다. */
@Component
class PublicBidNoticeLatestResultRowSource internal constructor(
    private val dsl: DSLContext,
) {
    /**
     * 공사는 공고 한 행, 물품·용역은 분류별 한 행이 되도록 최근 결과를 접어 전체 건수와 페이지를 정할 후보를 만든다.
     *
     * 참여 업체는 결과마다 수백 행까지 쌓이므로 후보를 만들 때 읽지 않는다. 표시할 1순위 업체는 페이지가 정해진 뒤 [create]로 읽는다.
     *
     * @param noticeCondition 공고와 분류만으로 판단하는 조건. 한 표시 행의 모든 회차에 똑같이 적용되므로 최근 회차를 고르기 전에 걸러도 결과가 같다.
     * @param noticeKeywordCondition 공고 항목이 검색어와 맞는지 보는 조건. 1순위 업체명 검색과 OR로 묶이므로 거르지 않고 값으로만 넘긴다.
     */
    internal fun candidates(
        noticeCondition: Condition,
        noticeKeywordCondition: Condition,
    ): PublicBidNoticeResultCandidates {
        val displayRowKey = displayRowKey()
        val table =
            dsl
                .select(
                    BID_NOTICE_RESULTS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                    displayRowKey.`as`(DISPLAY_ROW_KEY),
                    BID_NOTICE_RESULTS.ID.`as`(BID_RESULT_ID),
                    BID_NOTICE_RESULTS.RESULT_STATUS.`as`(RESULT_STATUS),
                    BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT.`as`(SUCCESSFUL_BID_AMOUNT),
                    DSL
                        .coalesce(BID_NOTICE_RESULTS.ACTUAL_OPEN_AT, BID_NOTICE_RESULTS.PLANNED_OPEN_AT, BID_NOTICES.OPEN_DATE)
                        .`as`(OPEN_AT),
                    DSL.field(noticeKeywordCondition).`as`(NOTICE_KEYWORD_MATCHED),
                ).distinctOn(BID_NOTICE_RESULTS.BID_NOTICE_ID, displayRowKey)
                .from(BID_NOTICE_RESULTS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                .where(BID_NOTICE_RESULTS.DELETED_AT.isNull)
                .and(noticeCondition)
                // 가장 최근 회차가 아직 미발표이면 과거 결과를 대신 노출하지 않도록 상태 필터는 바깥 query에서 적용한다.
                .orderBy(
                    BID_NOTICE_RESULTS.BID_NOTICE_ID.asc(),
                    displayRowKey.asc(),
                    BID_NOTICE_RESULTS.RBID_NO.desc(),
                    BID_NOTICE_RESULTS.ID.desc(),
                ).asTable(CANDIDATE_TABLE_NAME)
        val firstPlaceName =
            firstPlace(
                dsl.select(BID_NOTICE_RESULT_PARTICIPANTS.PARTICIPANT_NAME),
                nullableField(table, BID_RESULT_ID, Long::class.java),
            )
        return PublicBidNoticeResultCandidates(
            table = table,
            bidNoticeId = requiredField(table, BID_NOTICE_ID, Long::class.java),
            displayRowKey = nullableField(table, DISPLAY_ROW_KEY, String::class.java),
            bidResultId = requiredField(table, BID_RESULT_ID, Long::class.java),
            status = requiredField(table, RESULT_STATUS, String::class.java),
            successfulBidAmount = nullableField(table, SUCCESSFUL_BID_AMOUNT, BigDecimal::class.java),
            openAt = nullableField(table, OPEN_AT, OffsetDateTime::class.java),
            noticeKeywordMatched = nullableField(table, NOTICE_KEYWORD_MATCHED, Boolean::class.javaObjectType),
            firstPlaceName = DSL.field(firstPlaceName),
        )
    }

    /** 페이지에 들어간 결과 ID에만 결과 표시값과 개찰 1순위 업체를 붙인다. 후보에서 이미 최근 회차만 골랐으므로 다시 접지 않는다. */
    internal fun create(bidResultIds: Set<Long>): PublicBidNoticeLatestResultRows {
        val participants = BID_NOTICE_RESULT_PARTICIPANTS
        val firstPlace =
            DSL
                .lateral(
                    firstPlace(
                        dsl.select(participants.ID, participants.PARTICIPANT_NAME, participants.BID_RATE),
                        BID_NOTICE_RESULTS.ID,
                    ),
                ).`as`("opening_first_place")
        val table =
            dsl
                .select(
                    BID_NOTICE_RESULTS.BID_NOTICE_ID.`as`(BID_NOTICE_ID),
                    displayRowKey().`as`(DISPLAY_ROW_KEY),
                    BID_NOTICE_RESULTS.ID.`as`(BID_RESULT_ID),
                    BID_NOTICE_RESULTS.RBID_NO.`as`(REBID_NO),
                    BID_NOTICE_RESULTS.RESULT_STATUS.`as`(RESULT_STATUS),
                    BID_NOTICE_RESULTS.PLANNED_OPEN_AT.`as`(PLANNED_OPEN_AT),
                    BID_NOTICE_RESULTS.ACTUAL_OPEN_AT.`as`(ACTUAL_OPEN_AT),
                    BID_NOTICE_RESULTS.PARTICIPANT_COUNT.`as`(PARTICIPANT_COUNT),
                    BID_NOTICE_RESULTS.WINNER_NAME.`as`(WINNER_NAME),
                    BID_NOTICE_RESULTS.SUCCESSFUL_BID_AMOUNT.`as`(SUCCESSFUL_BID_AMOUNT),
                    BID_NOTICE_RESULTS.SUCCESSFUL_BID_RATE.`as`(SUCCESSFUL_BID_RATE),
                    requireNotNull(firstPlace.field(participants.ID)).`as`("first_place_id"),
                    requireNotNull(firstPlace.field(participants.PARTICIPANT_NAME)).`as`("first_place_name"),
                    requireNotNull(firstPlace.field(participants.BID_RATE)).`as`("first_place_rate"),
                ).from(BID_NOTICE_RESULTS)
                .join(BID_NOTICES)
                .on(BID_NOTICES.ID.eq(BID_NOTICE_RESULTS.BID_NOTICE_ID))
                .leftJoin(firstPlace)
                .on(DSL.trueCondition())
                .where(BID_NOTICE_RESULTS.ID.`in`(bidResultIds))
                .asTable(TABLE_NAME)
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

    /** 공사는 분류와 관계없이 공고 하나로, 물품·용역은 분류번호별로 같은 표시 행에 묶는다. */
    private fun displayRowKey(): Field<String?> =
        DSL.coalesce(
            DSL
                .case_()
                .`when`(
                    BID_NOTICES.BID_TYPE.eq(DSL.inline(BidType.CONSTRUCTION.name)),
                    DSL.inline(NOTICE_ROW_KEY),
                ).otherwise(BID_NOTICE_RESULTS.BID_CLSFC_NO),
            DSL.inline(NOTICE_ROW_KEY),
        )

    /** 상세 조회와 동일하게 원천 순서와 ID로 동점 1순위 중 한 업체만 고른다. */
    private fun <R : Record> firstPlace(
        select: SelectSelectStep<R>,
        bidResultId: Field<Long?>,
    ): Select<R> {
        val participants = BID_NOTICE_RESULT_PARTICIPANTS
        return select
            .from(participants)
            .where(participants.BID_RESULT_ID.eq(bidResultId))
            .and(participants.DELETED_AT.isNull)
            // 1순위 인덱스의 조건과 글자까지 같아야 쓰이므로 값을 SQL에 직접 적는다.
            .and(participants.OPENING_RANK.eq(DSL.inline("1")))
            .orderBy(participants.SOURCE_ROW_ORDER, participants.ID)
            .limit(1)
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
        private const val CANDIDATE_TABLE_NAME = "public_bid_notice_result_candidates"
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
        private const val OPEN_AT = "open_at"
        private const val NOTICE_KEYWORD_MATCHED = "notice_keyword_matched"
    }
}

/** RESULT 목록의 전체 건수와 페이지를 정할 때 쓰는 최신 결과 후보다. */
internal data class PublicBidNoticeResultCandidates(
    val table: Table<out Record>,
    val bidNoticeId: Field<Long>,
    val displayRowKey: Field<String?>,
    val bidResultId: Field<Long>,
    val status: Field<String>,
    val successfulBidAmount: Field<BigDecimal?>,
    val openAt: Field<OffsetDateTime?>,
    val noticeKeywordMatched: Field<Boolean?>,
    /** 후보마다 참여 업체를 따로 찾는 식이라 업체명 검색에만 쓴다. */
    val firstPlaceName: Field<String?>,
)

/** 페이지에 들어간 RESULT 행에 표시할 최신 결과 필드다. */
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
