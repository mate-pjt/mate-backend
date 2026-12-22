package kr.co.mate.mate_api.adapter.out.persistence.bid.adminlist

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeCommonConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeFinalIndustryConditionBuilder
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeQuerySpecFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfilter.AdminBidNoticeFilterConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRows
import kr.co.mate.mate_api.adapter.out.persistence.bid.restriction.BidNoticeParticipationRegionCurrentConditionBuilder
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeAmountPresence
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.list.AdminBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import org.assertj.core.api.Assertions.assertThat
import org.jooq.impl.DSL
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class AdminBidNoticeListRowQuerySpecFactoryTest {
    private val regionConditionBuilder = BidNoticeParticipationRegionCurrentConditionBuilder()
    private val adminFilterFactory =
        AdminBidNoticeFilterConditionFactory(
            BidNoticeFinalIndustryConditionBuilder(),
            regionConditionBuilder,
        )
    private val factory =
        AdminBidNoticeListRowQuerySpecFactory(
            BidNoticeQuerySpecFactory(
                Clock.systemUTC(),
                BidNoticeCommonConditionFactory(),
                BidNoticeProgressConditionFactory(),
                adminFilterFactory,
                BidNoticeFinalIndustryConditionBuilder(),
                regionConditionBuilder,
                BidNoticeUserPublicationConditionFactory(),
            ),
            adminFilterFactory,
        )
    private val table = DSL.table(DSL.name("admin_rows"))
    private val rows =
        BidNoticeClassificationRows(
            table = table,
            bidNoticeId = DSL.field(DSL.name("admin_rows", "bid_notice_id"), Long::class.java),
            bidClsfcNo = DSL.field(DSL.name("admin_rows", "bid_clsfc_no"), String::class.java),
            observedAt = DSL.field(DSL.name("admin_rows", "observed_at"), OffsetDateTime::class.java),
            knownClassificationCount = DSL.field(DSL.name("admin_rows", "known_count"), Int::class.java),
            baseAmount = DSL.field(DSL.name("admin_rows", "base_amount"), BigDecimal::class.java),
        )

    @Test
    @DisplayName("행 query spec은 공고 공통 조건과 현재 행 관리자 조건을 결합한다")
    fun condition_combinesCommonAndRowAdminConditions() {
        val condition = factory.condition(query(amountPresence = AdminBidNoticeAmountPresence.HAS_VALUE), rows).toString()

        assertThat(condition).contains("bid_notices", "deleted_at", "admin_rows", "base_amount", "is not null")
    }

    @Test
    @DisplayName("모든 관리자 sort는 ID ASC 뒤 canonical tie-break를 정확히 한 번 적용한다")
    fun orderFields_allSorts_appendCanonicalOnce() {
        AdminBidNoticeListSort.entries.forEach { sort ->
            val fields = factory.orderFields(query(sort = sort), rows)

            assertThat(fields).hasSize(4)
            assertThat(fields[1].toString()).contains("id", "asc")
            assertThat(fields[2].toString()).contains("length", "bid_clsfc_no", "asc")
            assertThat(fields[3].toString()).contains("bid_clsfc_no", "asc")
        }
    }

    private fun query(
        amountPresence: AdminBidNoticeAmountPresence? = null,
        sort: AdminBidNoticeListSort = AdminBidNoticeListSort.BID_CLOSE_ASC,
    ): AdminBidNoticeListRowPageQuery {
        val requestedAt = OffsetDateTime.of(2026, 8, 21, 9, 0, 0, 0, ZoneOffset.ofHours(9))
        return AdminBidNoticeListRowPageQuery(
            noticeQuery =
                BidNoticePageQuery(
                    keyword = null,
                    bidTypes = emptySet(),
                    statuses = emptySet(),
                    progressStates = emptySet(),
                    regionCodes = emptySet(),
                    industryCodes = emptySet(),
                    contractMethods = emptySet(),
                    noticePublishedFrom = null,
                    noticePublishedTo = null,
                    bidCloseFrom = null,
                    bidCloseTo = null,
                    estimatedPriceMin = null,
                    estimatedPriceMax = null,
                    page = 0,
                    size = 20,
                    sort = BidNoticeListSort.BID_CLOSE_ASC,
                    requestedAt = requestedAt,
                ),
            adminQuery =
                AdminBidNoticeListQuery(
                    publicQuery = BidNoticeListQuery(),
                    amountPresence = amountPresence,
                    sort = sort,
                ),
        )
    }
}
