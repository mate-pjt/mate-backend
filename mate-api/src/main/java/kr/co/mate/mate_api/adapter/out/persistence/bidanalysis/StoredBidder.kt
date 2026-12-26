package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_OPENING_BIDDERS
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL

/** 어느 개찰도 상호를 알려 주지 않은 업체의 이름. 이런 업체도 목록에서 빠지지 않게 한다. */
internal const val UNKNOWN_COMPANY_NAME = "업체명 미제공"

private val COMPANY_NAME: Field<String?> =
    DSL.coalesce(BID_OPENING_BIDDERS.COMPANY_NAME, DSL.inline(UNKNOWN_COMPANY_NAME)).`as`("bidder_company_name")

/**
 * 참여한 개찰 중 한 시도 업체만 참가할 수 있던 가장 최근 개찰의 시도다. 그런 개찰이 없으면 NULL이다.
 *
 * 업체의 개찰을 색인으로 먼저 모은 뒤 고른다(OFFSET 0). 한 쿼리로 합쳐지면 드물게 투찰한 업체마다 모든 개찰을 훑는다.
 */
private val REGION_NAME: Field<String?> =
    DSL
        .field(
            """
            (SELECT mine.region_name
             FROM (SELECT region_name, opened_at, bid_result_id
                   FROM bid_opening_analyses WHERE bidder_ids @> ARRAY[{0}] OFFSET 0) AS mine
             WHERE mine.region_name IS NOT NULL
             ORDER BY mine.opened_at DESC, mine.bid_result_id DESC
             LIMIT 1)
            """.trimIndent(),
            String::class.java,
            BID_OPENING_BIDDERS.ID,
        ).`as`("bidder_region_name")

/** BID_OPENING_BIDDERS를 읽는 조회에서 업체 하나를 만드는 데 필요한 열이다. */
internal val STORED_BIDDER_FIELDS: List<Field<*>> = listOf(BID_OPENING_BIDDERS.ID, COMPANY_NAME, REGION_NAME)

/** @receiver [STORED_BIDDER_FIELDS]를 읽은 줄 */
internal fun Record.toBidder() =
    BidderReadModel(
        bidderId = requireNotNull(this[BID_OPENING_BIDDERS.ID]),
        companyName = requireNotNull(this[COMPANY_NAME]),
        regionName = this[REGION_NAME],
    )
