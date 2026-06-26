package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeQueryPersistenceAdapter::class, TestcontainersConfiguration::class, FixedClockConfiguration::class)
class BidNoticeQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var bidNoticeQueryPort: BidNoticeQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("목록 조회는 active 공고만 마감일 오름차순, id 내림차순으로 반환한다")
    fun findPage_defaultSort_excludesSoftDeletedAndOrdersByCloseDate() {
        insertNotice(id = 1L, bidNtceNo = "LATE", noticeName = "늦은 공고", bidEndDate = closeAt("2026-07-02T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "SAME-OLD", noticeName = "같은 마감 낮은 id", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "NULL", noticeName = "마감일 없음", bidEndDate = null)
        insertNotice(id = 4L, bidNtceNo = "SAME-NEW", noticeName = "같은 마감 높은 id", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(
            id = 5L,
            bidNtceNo = "DELETED",
            noticeName = "삭제 공고",
            bidEndDate = closeAt("2026-06-30T10:00:00+09:00"),
            deleted = true,
        )

        val result = bidNoticeQueryPort.findPage(pageQuery(size = 10))

        assertThat(result.totalElements).isEqualTo(4)
        assertThat(result.items)
            .extracting<Long> { it.id }
            .containsExactly(4L, 2L, 1L, 3L)
    }

    @ParameterizedTest(name = "{0} 검색은 {1} 공고를 찾는다")
    @CsvSource(
        "환경개선, NOTICE",
        "조달청, ORDER",
        "대전시청, DEMAND",
        "R25BK, R25BK",
    )
    @DisplayName("keyword는 공고명, 공고기관, 수요기관, 공고번호에 부분 검색으로 적용된다")
    fun findPage_keywordSearch_matchesConfiguredFields(
        keyword: String,
        expectedBidNtceNo: String,
    ) {
        insertNotice(id = 1L, bidNtceNo = "NOTICE", noticeName = "환경개선공사")
        insertNotice(id = 2L, bidNtceNo = "ORDER", orderAgencyName = "조달청")
        insertNotice(id = 3L, bidNtceNo = "DEMAND", demandAgencyName = "대전시청")
        insertNotice(id = 4L, bidNtceNo = "R25BK", noticeName = "번호 검색 공고")

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = keyword, size = 10))

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly(expectedBidNtceNo)
    }

    @Test
    @DisplayName("keyword 검색은 대소문자를 무시한다")
    fun findPage_keywordSearch_ignoresCase() {
        insertNotice(id = 1L, bidNtceNo = "CASE", noticeName = "Alpha 환경개선공사")
        insertNotice(id = 2L, bidNtceNo = "MISS", noticeName = "다른 공고")

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = "alpha", size = 10))

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("CASE")
    }

    @Test
    @DisplayName("blank keyword는 검색 조건에서 제외된다")
    fun findPage_blankKeyword_ignoresKeywordCondition() {
        insertNotice(id = 1L, bidNtceNo = "FIRST", bidEndDate = closeAt("2026-07-01T10:00:00+09:00"))
        insertNotice(id = 2L, bidNtceNo = "SECOND", bidEndDate = closeAt("2026-07-02T10:00:00+09:00"))

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = "   ", size = 10))

        assertThat(result.totalElements).isEqualTo(2)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("FIRST", "SECOND")
    }

    @Test
    @DisplayName("투찰 마감일 범위는 KST 날짜의 시작부터 다음날 시작 전까지 적용된다")
    fun findPage_bidCloseRange_filtersByKstDateBoundary() {
        insertNotice(id = 1L, bidNtceNo = "BEFORE", bidEndDate = closeAt("2026-06-30T23:59:59+09:00"))
        insertNotice(id = 2L, bidNtceNo = "FROM", bidEndDate = closeAt("2026-07-01T00:00:00+09:00"))
        insertNotice(id = 3L, bidNtceNo = "TO", bidEndDate = closeAt("2026-07-31T23:59:59+09:00"))
        insertNotice(id = 4L, bidNtceNo = "AFTER", bidEndDate = closeAt("2026-08-01T00:00:00+09:00"))

        val result =
            bidNoticeQueryPort.findPage(
                pageQuery(
                    bidCloseFrom = LocalDate.of(2026, 7, 1),
                    bidCloseTo = LocalDate.of(2026, 7, 31),
                    size = 10,
                ),
            )

        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("FROM", "TO")
    }

    @Test
    @DisplayName("목록 조회는 limit offset과 total count를 함께 반환한다")
    fun findPage_pagination_returnsRequestedPageAndTotalCount() {
        (1L..5L).forEach { index ->
            insertNotice(
                id = index,
                bidNtceNo = "PAGE-$index",
                bidEndDate = closeAt("2026-07-0${index}T10:00:00+09:00"),
            )
        }

        val result = bidNoticeQueryPort.findPage(pageQuery(page = 1, size = 2))

        assertThat(result.page).isEqualTo(1)
        assertThat(result.size).isEqualTo(2)
        assertThat(result.totalElements).isEqualTo(5)
        assertThat(result.items)
            .extracting<String> { it.bidNtceNo }
            .containsExactly("PAGE-3", "PAGE-4")
    }

    @Test
    @DisplayName("조건에 맞는 공고가 없으면 빈 page를 반환한다")
    fun findPage_noMatch_returnsEmptyPage() {
        insertNotice(id = 1L, bidNtceNo = "NO-MATCH", noticeName = "다른 공고")

        val result = bidNoticeQueryPort.findPage(pageQuery(keyword = "없는검색어"))

        assertThat(result.items).isEmpty()
        assertThat(result.totalElements).isZero()
    }

    private fun pageQuery(
        keyword: String? = null,
        bidCloseFrom: LocalDate? = null,
        bidCloseTo: LocalDate? = null,
        page: Int = 0,
        size: Int = 20,
    ): BidNoticePageQuery =
        BidNoticePageQuery(
            keyword = keyword,
            bidCloseFrom = bidCloseFrom,
            bidCloseTo = bidCloseTo,
            page = page,
            size = size,
            sort = BidNoticeListSort.BID_CLOSE_ASC,
        )

    private fun insertNotice(
        id: Long,
        bidNtceNo: String,
        bidNtceOrd: String = "00",
        noticeName: String = "테스트 공고",
        bidEndDate: OffsetDateTime? = closeAt("2026-07-01T10:00:00+09:00"),
        orderAgencyName: String? = "공고기관",
        demandAgencyName: String? = "수요기관",
        deleted: Boolean = false,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notices (
                id,
                bid_ntce_no,
                bid_ntce_ord,
                notice_name,
                bid_type,
                status,
                bid_begin_date,
                bid_end_date,
                open_date,
                order_agency_name,
                demand_agency_name,
                budget_amount,
                estimated_price,
                base_price,
                lower_bound_rate,
                deleted_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            bidNtceNo,
            bidNtceOrd,
            noticeName,
            BidType.CONSTRUCTION.name,
            BidNoticeStatus.NORMAL.name,
            closeAt("2026-06-25T10:00:00+09:00"),
            bidEndDate,
            closeAt("2026-07-01T11:00:00+09:00"),
            orderAgencyName,
            demandAgencyName,
            83_100_000L,
            80_900_909L,
            null,
            BigDecimal("87.745"),
            if (deleted) closeAt("2026-07-01T12:00:00+09:00") else null,
        )
    }

    private fun closeAt(value: String): OffsetDateTime = OffsetDateTime.parse(value)
}
