package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeProgressState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime

/** 전체 목록의 건수 조건이 원래 뜻과 같은 공고를 고르고, 공고 표 전체를 읽지 않는지 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class PublicBidNoticeActiveCountIntegrationTest {
    @Autowired
    private lateinit var port: PublicBidNoticeListRowQueryPort

    @Autowired
    private lateinit var spec: PublicBidNoticeListRowQuerySpecFactory

    @Autowired
    private lateinit var resultRows: PublicBidNoticeLatestResultRowSource

    @Autowired
    private lateinit var progress: BidNoticeProgressConditionFactory

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        // 되돌리면 통째로 버려지는 새 표 파일에 넣어 다른 테스트에 행과 통계를 남기지 않는다.
        jdbc.execute("TRUNCATE TABLE bid_notices CASCADE")
        jdbc.execute("SET LOCAL session_replication_role = replica")
        SEED.forEach(jdbc::execute)
        jdbc.execute("SET LOCAL session_replication_role = origin")
        listOf("bid_notices", "bid_notice_user_publications", "bid_notice_results").forEach { jdbc.execute("ANALYZE $it") }
    }

    @Test
    @DisplayName("시작일·마감일·개찰일의 없음·과거·조회 시각·미래 조합과 차수·결과·취소가 섞여도 정의와 같은 공고와 건수를 내고, 모두 예정이나 진행 중이다")
    fun findPage_all_matchesReference() {
        val expected = jdbc.queryForList(REFERENCE_SQL, Long::class.java)

        val page = port.findPage(allQuery())

        assertThat(expected).isNotEmpty()
        assertThat(page.items.map { it.notice.id }).containsExactlyInAnyOrderElementsOf(expected)
        assertThat(page.totalElements).isEqualTo(expected.size.toLong())
        assertThat(page.items.map { it.notice.progressState })
            .containsOnly(BidNoticeProgressState.UPCOMING, BidNoticeProgressState.OPEN)
    }

    @Test
    @DisplayName("마감일이 없는 공고는 개찰일이 지나면 마감이고, 개찰 전이거나 개찰일도 없으면 진행 중이다")
    fun condition_withoutDeadline_usesOpenDate() {
        fun idsIn(state: BidNoticeProgressState) =
            dsl
                .select(BID_NOTICES.ID)
                .from(BID_NOTICES)
                .where(progress.condition(state, OffsetDateTime.parse(REQUESTED_AT)))
                .and(BID_NOTICES.ID.`in`(OPENED_YESTERDAY, OPENS_NOW, OPENS_TOMORROW, NO_DATES))
                .fetch(BID_NOTICES.ID)

        assertThat(idsIn(BidNoticeProgressState.CLOSED)).containsExactlyInAnyOrder(OPENED_YESTERDAY, OPENS_NOW)
        assertThat(idsIn(BidNoticeProgressState.OPEN)).containsExactlyInAnyOrder(OPENS_TOMORROW, NO_DATES)
    }

    @Test
    @DisplayName("건수 조건은 새 차수·진행 중·결과 발표 인덱스를 쓴다")
    fun candidateCondition_usesNarrowIndexes() {
        forceIndexes()

        val plan =
            dsl
                .explain(
                    dsl
                        .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE)
                        .from(BID_NOTICES)
                        .where(spec.candidateCondition(allQuery())),
                ).plan()

        assertThat(plan)
            .contains("Index Only Scan using idx_bid_notices_upcoming_or_open on")
            .contains("Index Only Scan using idx_bid_notices_later_round")
            .contains("idx_bn_result_available_notice")
    }

    @Test
    @DisplayName("마감순으로 보면 공사만 골라도 마감이 가까운 공고부터 나오고 마감일이 없는 공고는 마지막이다")
    fun findPage_closingOrder_matchesReference() {
        val expected = jdbc.queryForList("$REFERENCE_SQL ORDER BY n.bid_end_date NULLS LAST, n.id", Long::class.java)
        val size = 7

        listOf(emptySet(), setOf(BidType.CONSTRUCTION)).forEach { bidTypes ->
            val pages = (0..expected.size / size).flatMap { port.findPage(closingOrderQuery(it, size, bidTypes)).items }

            assertThat(pages.map { it.notice.id }).containsExactlyElementsOf(expected)
        }
    }

    @Test
    @DisplayName("마감순 페이지는 마감일 인덱스를 따라 지난 공고를 읽지 않는다")
    fun page_closingOrder_skipsClosedNotices() {
        forceIndexes()

        val page = PublicBidNoticeActiveRows(dsl, spec, closingOrderQuery(page = 0, size = 20)).page()
        val constructionQuery = closingOrderQuery(page = 0, size = 20, bidTypes = setOf(BidType.CONSTRUCTION))
        val constructionPage =
            dsl.selectSortedNotices(spec, constructionQuery, spec.constructionCondition(constructionQuery)).limit(20)

        listOf(dsl.selectFrom(page.table), constructionPage).forEach {
            assertThat(dsl.explain(it).plan())
                .contains("idx_bid_notices_upcoming_or_open")
                .doesNotContain("idx_bid_notices_bid_end_date")
        }
    }

    @Test
    @DisplayName("검색어·계약방법·금액·공동수급·날짜 필터와 정렬은 공고 본문을 읽지 않는다")
    fun candidateCondition_filters_useNarrowIndexes() {
        forceIndexes()
        val query = filteredQuery(BidNoticeListView.ALL)

        val plan =
            dsl
                .explain(
                    dsl
                        .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE, BID_NOTICES.NOTICE_PUBLISHED_AT, BID_NOTICES.BID_END_DATE)
                        .from(BID_NOTICES)
                        .where(spec.candidateCondition(query)),
                ).plan()

        assertThat(plan).contains("Index Only Scan using idx_bid_notices_upcoming_or_open_filter")
    }

    @Test
    @DisplayName("검색어 없는 결과 목록 필터는 공고 본문을 읽지 않는다")
    fun resultCandidates_filters_useNarrowIndexes() {
        forceIndexes()

        assertThat(resultPlan(filteredQuery(BidNoticeListView.RESULT, keyword = null)))
            .contains("Index Only Scan using idx_bid_notices_result_candidate")
    }

    @Test
    @DisplayName("결과 목록을 검색하면 1순위 업체는 전용 인덱스로 찾는다")
    fun resultCandidates_keyword_usesFirstPlaceIndex() {
        forceIndexes()

        assertThat(resultPlan(filteredQuery(BidNoticeListView.RESULT)))
            .contains("Index Only Scan using idx_bn_result_participants_first_place")
    }

    /** 실제 결과 목록과 같은 공고 조건·검색 조건·결과 조건을 모두 넣은 실행 계획이다. */
    private fun resultPlan(query: PublicBidNoticeListRowPageQuery): String {
        val candidates = resultRows.candidates(spec.resultNoticeCondition(query), spec.resultNoticeKeywordCondition(query))
        return dsl
            .explain(dsl.select(candidates.bidResultId).from(candidates.table).where(spec.resultCondition(query, candidates)))
            .plan()
    }

    /** 표가 작으면 통째로 읽는 편이 싸므로, 인덱스를 쓸 수 있는 식인지만 보려고 다른 읽기 방법을 끈다. */
    private fun forceIndexes() {
        listOf("enable_seqscan", "enable_bitmapscan", "enable_hashjoin", "enable_mergejoin").forEach { jdbc.execute("SET LOCAL $it = off") }
        // 운영처럼 정리된 표여야 인덱스만 읽는 편이 싸다. VACUUM은 트랜잭션 안에서 돌릴 수 없어 정리됐다는 표시만 바꾼다.
        jdbc.execute("UPDATE pg_class SET relallvisible = relpages WHERE oid = 'bid_notices'::regclass")
    }

    private fun filteredQuery(
        view: BidNoticeListView,
        keyword: String? = "공고",
    ) = allQuery().let {
        it.copy(
            noticeQuery =
                it.noticeQuery.copy(
                    keyword = keyword,
                    regionCodes = setOf("11"),
                    industryCodes = setOf("0037"),
                    contractMethods = setOf(ContractMethod.LIMITED),
                ),
            view = view,
            dateType = PersonalBidNoticeDateType.PARTICIPATION_DEADLINE,
            dateFrom = LocalDate.parse("2026-07-01"),
            amountType = PersonalBidNoticeAmountType.ESTIMATED_PRICE,
            amountMin = 1,
            jointContract = PersonalBidNoticeJointContract.AVAILABLE,
        )
    }

    private fun closingOrderQuery(
        page: Int,
        size: Int,
        bidTypes: Set<BidType> = emptySet(),
    ) = allQuery().let {
        it.copy(
            noticeQuery = it.noticeQuery.copy(page = page, size = size, bidTypes = bidTypes, sort = BidNoticeListSort.BID_CLOSE_ASC),
        )
    }

    private fun allQuery() =
        PublicBidNoticeListRowPageQuery(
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
                    size = 1_000,
                    sort = BidNoticeListSort.NOTICE_PUBLISHED_DESC,
                    requestedAt = OffsetDateTime.parse(REQUESTED_AT),
                ),
            view = BidNoticeListView.ALL,
            dateType = null,
            dateFrom = null,
            dateTo = null,
            amountType = null,
            amountMin = null,
            amountMax = null,
            regionOnly = false,
            jointContract = PersonalBidNoticeJointContract.ALL,
        )

    private companion object {
        const val REQUESTED_AT = "2026-07-10T09:00:00+09:00"

        // 시작일과 마감일이 모두 없고 개찰일만 다른 공고 번호다.
        const val OPENED_YESTERDAY = 16L
        const val OPENS_NOW = 32L
        const val OPENS_TOMORROW = 48L
        const val NO_DATES = 64L

        /** 번호 1~64는 시작일·마감일·개찰일 조합 전부이고, 그 뒤로 같은 조합에 차수·취소·삭제·미공개·결과를 섞는다. 끝난 공고를 더해 표를 키운다. */
        val SEED =
            listOf(
                """
                INSERT INTO bid_notices (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_begin_date, bid_end_date,
                                         open_date, notice_published_at, deleted_at)
                SELECT g, 'R' || CASE WHEN g > 64 AND g % 5 = 0 THEN g - 1 ELSE g END,
                       CASE WHEN g > 64 AND g % 5 = 0 THEN (ARRAY['001', '01', 'A1'])[g % 3 + 1] ELSE (ARRAY['000', '00'])[g % 2 + 1] END,
                       '공고 ' || g, 'CONSTRUCTION', CASE WHEN g > 64 AND g % 7 = 0 THEN 'CANCELLED' ELSE 'NORMAL' END,
                       (ARRAY[NULL, t - interval '1 day', t, t + interval '1 day'])[g % 4 + 1],
                       (ARRAY[NULL, t - interval '1 day', t, t + interval '1 day'])[(g / 4) % 4 + 1],
                       (ARRAY[NULL, t - interval '1 day', t, t + interval '1 day'])[(g / 16) % 4 + 1],
                       t - make_interval(hours => g), CASE WHEN g > 64 AND g % 11 = 0 THEN t END
                  FROM generate_series(1, 400) g, (SELECT TIMESTAMPTZ '$REQUESTED_AT' AS t) now_at
                """,
                """
                INSERT INTO bid_notices (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, bid_begin_date, bid_end_date)
                SELECT g, 'C' || g, '000', '끝난 공고 ' || g, 'CONSTRUCTION', 'NORMAL', TIMESTAMPTZ '$REQUESTED_AT' - interval '9 days',
                       TIMESTAMPTZ '$REQUESTED_AT' - make_interval(mins => g)
                  FROM generate_series(1001, 4000) g
                """,
                """
                INSERT INTO bid_notice_user_publications (bid_notice_id, published_at)
                SELECT id, now() FROM bid_notices WHERE id <= 64 OR id % 13 <> 0
                """,
                """
                INSERT INTO bid_notice_results (id, bid_notice_id, bid_clsfc_no, rbid_no, result_status, deleted_at)
                SELECT id, id, '1', '000', (ARRAY['AWARDED', 'NOT_PUBLISHED', 'REBID'])[(id / 6) % 3 + 1], CASE WHEN id % 4 = 0 THEN now() END
                  FROM bid_notices WHERE id > 64 AND id % 6 = 0
                """,
                """
                INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status)
                SELECT id, 'UNCHECKED' FROM bid_notices
                """,
                "INSERT INTO bid_notice_a_values (bid_notice_id) SELECT id FROM bid_notices",
            )

        /** 시작 전이거나 마감 전인 공고 중 취소·결과 발표·옛 차수를 뺀 정의다. 마감일이 없으면 개찰일로, 둘 다 없으면 마감 전으로 본다. */
        const val REFERENCE_SQL = """
            WITH shown AS (
                SELECT n.*, EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id) AS published,
                       CASE WHEN bid_ntce_ord !~ '[^0-9]' THEN bid_ntce_ord::numeric END AS round
                  FROM bid_notices n WHERE deleted_at IS NULL
            )
            SELECT n.id FROM shown n
             WHERE n.published AND n.status <> 'CANCELLED'
               AND (n.bid_begin_date > TIMESTAMPTZ '$REQUESTED_AT' OR n.bid_end_date > TIMESTAMPTZ '$REQUESTED_AT'
                    OR (n.bid_end_date IS NULL AND (n.open_date IS NULL OR n.open_date > TIMESTAMPTZ '$REQUESTED_AT')))
               AND NOT EXISTS (SELECT 1 FROM bid_notice_results r WHERE r.bid_notice_id = n.id AND r.deleted_at IS NULL
                                  AND r.result_status <> 'NOT_PUBLISHED')
               AND NOT EXISTS (SELECT 1 FROM shown o WHERE o.bid_ntce_no = n.bid_ntce_no AND o.round > n.round
                                  AND (o.published OR o.status = 'CANCELLED'))
        """
    }
}
