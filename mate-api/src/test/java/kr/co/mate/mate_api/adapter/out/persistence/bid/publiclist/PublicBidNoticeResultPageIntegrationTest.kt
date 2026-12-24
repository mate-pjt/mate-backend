package kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** 결과 목록이 페이지부터 자르더라도, 모든 표시 행을 펼친 뒤 거르고 정렬한 기준 SQL과 같은 행·순서·건수를 내는지 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class PublicBidNoticeResultPageIntegrationTest {
    @Autowired
    private lateinit var port: PublicBidNoticeListRowQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        // 같은 DB를 쓰는 다른 테스트에 rollback된 행과 통계가 남지 않도록, 되돌리면 통째로 버려지는 새 표 파일에 넣는다.
        jdbc.execute("TRUNCATE TABLE bid_notices CASCADE")
        // 수집 원문·작업 행은 이 조회가 읽지 않으므로 이 transaction 안에서만 참조 검사를 끄고 넣는다.
        jdbc.execute("SET LOCAL session_replication_role = replica")
        SEED.forEach(jdbc::execute)
        jdbc.execute("SET LOCAL session_replication_role = origin")
        // 통계가 없으면 한 행짜리 표로 보고 전체 집계를 행마다 되풀이하는 계획을 골라 수십 초씩 걸린다.
        SEEDED_TABLES.forEach { jdbc.execute("ANALYZE $it") }
        jdbc.execute("SET LOCAL statement_timeout = '30s'")
    }

    @ParameterizedTest
    @EnumSource(ResultFilter::class)
    @DisplayName("검색 조건마다 모든 페이지의 행, 순서, 전체 건수가 기준 SQL과 같다")
    fun findPage_result_matchesReferenceForEveryPage(filter: ResultFilter) {
        val expected = referenceRows(filter.predicate)
        assertThat(expected.isEmpty()).isEqualTo(filter == ResultFilter.NO_MATCH)
        val lastPage = expected.size / PAGE_SIZE + 1

        val pages = (0..lastPage).map { port.findPage(filter.apply(resultQuery(it))) }

        assertThat(pages.map { it.totalElements }).containsOnly(expected.size.toLong())
        assertThat(pages.last().items).isEmpty()
        assertThat(pages.flatMap { it.items }.map { it.toRow() }).containsExactlyElementsOf(expected)
    }

    /** 결과 목록의 원래 정의대로 전체 분류 행, 최근 회차, 1순위를 각각 모두 만든 뒤 결합한다. */
    private fun referenceRows(predicate: String): List<Row> =
        jdbc.query(
            """
            WITH classes AS (
                SELECT bid_notice_id, bid_classification_no AS cls FROM bid_notice_base_amounts
                 WHERE scope = 'CLASSIFICATION' AND deleted_at IS NULL
                UNION SELECT bid_notice_id, bid_clsfc_no FROM bid_notice_purchase_items WHERE deleted_at IS NULL
                UNION SELECT bid_notice_id, bid_clsfc_no FROM bid_notice_results WHERE deleted_at IS NULL
            ), display AS (
                SELECT n.id, c.cls, count(c.cls) OVER (PARTITION BY n.id) AS known_count
                  FROM bid_notices n
                  LEFT JOIN classes c ON c.bid_notice_id = n.id AND n.bid_type <> 'CONSTRUCTION'
            ), latest AS (
                SELECT r.*, CASE WHEN n.bid_type = 'CONSTRUCTION' THEN NULL ELSE r.bid_clsfc_no END AS cls,
                       row_number() OVER (
                           PARTITION BY r.bid_notice_id, CASE WHEN n.bid_type = 'CONSTRUCTION' THEN NULL ELSE r.bid_clsfc_no END
                           ORDER BY r.rbid_no DESC, r.id DESC
                       ) AS recency
                  FROM bid_notice_results r
                  JOIN bid_notices n ON n.id = r.bid_notice_id
                 WHERE r.deleted_at IS NULL
            ), first_place AS (
                SELECT p.*, row_number() OVER (PARTITION BY bid_result_id ORDER BY source_row_order, id) AS seq
                  FROM bid_notice_result_participants p
                 WHERE deleted_at IS NULL AND opening_rank = '1'
            )
            SELECT n.id, d.cls, d.known_count, a.base_amount, r.id AS result_id, r.result_status, f.participant_name, f.bid_rate
              FROM bid_notices n
              JOIN display d ON d.id = n.id
              JOIN latest r ON r.bid_notice_id = n.id AND r.recency = 1 AND r.cls IS NOT DISTINCT FROM d.cls
              LEFT JOIN first_place f ON f.bid_result_id = r.id AND f.seq = 1
              LEFT JOIN bid_notice_base_amounts a
                     ON a.bid_notice_id = n.id AND a.deleted_at IS NULL AND a.bid_classification_no IS NOT DISTINCT FROM d.cls
                    AND a.scope = CASE WHEN n.bid_type = 'CONSTRUCTION' THEN 'NOTICE' ELSE 'CLASSIFICATION' END
             WHERE n.deleted_at IS NULL
               AND EXISTS (SELECT 1 FROM bid_notice_user_publications p WHERE p.bid_notice_id = n.id)
               AND r.result_status <> 'NOT_PUBLISHED'
               AND ($predicate)
             ORDER BY coalesce(r.actual_open_at, r.planned_open_at, n.open_date) DESC NULLS LAST, n.id, length(d.cls), d.cls
            """.trimIndent(),
        ) { row, _ ->
            Row(
                noticeId = row.getLong("id"),
                bidClsfcNo = row.getString("cls"),
                knownClassificationCount = row.getInt("known_count"),
                baseAmount = row.getBigDecimal("base_amount"),
                resultId = row.getLong("result_id"),
                status = row.getString("result_status"),
                firstPlaceName = row.getString("participant_name"),
                firstPlaceRate = row.getBigDecimal("bid_rate"),
            )
        }

    private fun PublicBidNoticeListRowReadModel.toRow(): Row {
        val result = requireNotNull(resultSummary)
        return Row(
            noticeId = notice.id,
            bidClsfcNo = bidClsfcNo,
            knownClassificationCount = knownClassificationCount,
            baseAmount = baseAmount,
            resultId = result.bidResultId,
            status = result.status.name,
            firstPlaceName = result.openingFirstPlace?.companyName,
            firstPlaceRate = result.openingFirstPlace?.bidRate,
        )
    }

    private fun resultQuery(page: Int) =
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
                    page = page,
                    size = PAGE_SIZE,
                    sort = BidNoticeListSort.RESULT_OPEN_DESC,
                    requestedAt = OffsetDateTime.parse("2026-07-10T09:00:00+09:00"),
                ),
            view = BidNoticeListView.RESULT,
            dateType = null,
            dateFrom = null,
            dateTo = null,
            amountType = null,
            amountMin = null,
            amountMax = null,
            regionOnly = false,
            jointContract = PersonalBidNoticeJointContract.ALL,
        )

    private data class Row(
        val noticeId: Long,
        val bidClsfcNo: String?,
        val knownClassificationCount: Int,
        val baseAmount: BigDecimal?,
        val resultId: Long,
        val status: String,
        val firstPlaceName: String?,
        val firstPlaceRate: BigDecimal?,
    )

    /** 화면 검색 조건과, 같은 뜻을 기준 SQL의 표시 행에 적용한 조건이다. */
    enum class ResultFilter(
        val predicate: String,
        val apply: (PublicBidNoticeListRowPageQuery) -> PublicBidNoticeListRowPageQuery,
    ) {
        NONE("TRUE", { it }),
        NOTICE_KEYWORD(
            "n.notice_name LIKE '%도로%' OR n.demand_agency_name LIKE '%도로%' OR f.participant_name LIKE '%도로%'",
            { it.keyword(" 도로 ") },
        ),
        COMPANY_KEYWORD("f.participant_name LIKE '%한빛%'", { it.keyword("한빛") }),
        NO_MATCH("FALSE", { it.keyword("없는 업체") }),
        AWARD_AMOUNT(
            "r.successful_bid_amount BETWEEN 3000 AND 9000",
            { it.copy(successfulBidAmountMin = 3000, successfulBidAmountMax = 9000) },
        ),
        OPEN_DATE(
            "coalesce(r.actual_open_at, r.planned_open_at, n.open_date) >= '2026-07-02T00:00:00+09:00'" +
                " AND coalesce(r.actual_open_at, r.planned_open_at, n.open_date) < '2026-07-04T00:00:00+09:00'",
            { it.copy(dateFrom = LocalDate.parse("2026-07-02"), dateTo = LocalDate.parse("2026-07-03")) },
        ),
        BASE_PRICE(
            "a.base_amount BETWEEN 200 AND 700",
            { it.copy(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 200, amountMax = 700) },
        ),
        ESTIMATED_PRICE(
            "n.estimated_price >= 50000",
            { it.copy(amountType = PersonalBidNoticeAmountType.ESTIMATED_PRICE, amountMin = 50_000) },
        ),
        CONSTRUCTION("n.bid_type = 'CONSTRUCTION'", { it.bidTypes(BidType.CONSTRUCTION) }),
        JOINT_REQUIRED(
            "n.regional_mandatory_joint_contract_rule = 'APPLICABLE'",
            { it.copy(jointContract = PersonalBidNoticeJointContract.REQUIRED) },
        ),
        COMBINED(
            "n.bid_type <> 'CONSTRUCTION' AND a.base_amount >= 300 AND f.participant_name LIKE '%한빛%'",
            {
                it
                    .keyword("한빛")
                    .bidTypes(BidType.GOODS, BidType.SERVICE)
                    .copy(amountType = PersonalBidNoticeAmountType.BASE_PRICE, amountMin = 300)
            },
        ),
    }

    private companion object {
        const val PAGE_SIZE = 7

        val SEEDED_TABLES =
            listOf(
                "bid_notices",
                "bid_notice_user_publications",
                "bid_notice_base_amount_collection_states",
                "bid_notice_a_values",
                "bid_notice_base_amounts",
                "bid_notice_purchase_items",
                "bid_notice_results",
                "bid_notice_result_participants",
            )

        fun PublicBidNoticeListRowPageQuery.keyword(value: String) = copy(noticeQuery = noticeQuery.copy(keyword = value))

        fun PublicBidNoticeListRowPageQuery.bidTypes(vararg types: BidType) = copy(noticeQuery = noticeQuery.copy(bidTypes = types.toSet()))

        /**
         * 공고 120건에 삭제·미공개, 개찰일 동률·누락, 여러 분류와 재입찰, 미발표로 되돌아간 최근 회차, 삭제된 결과와
         * 동점·삭제된 1순위를 번호 규칙으로 섞는다. 결과 ID는 공고 번호 * 100 + 분류 순번 * 10 + 회차다.
         */
        val SEED =
            listOf(
                """
                INSERT INTO bid_notices (id, bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, demand_agency_name,
                                         open_date, estimated_price, regional_mandatory_joint_contract_rule, deleted_at)
                SELECT g, 'R' || g, '00', CASE WHEN g % 4 = 0 THEN '도로 공사 ' ELSE '일반 공고 ' END || g,
                       (ARRAY['CONSTRUCTION', 'GOODS', 'SERVICE'])[g % 3 + 1], 'NORMAL', CASE WHEN g % 5 = 0 THEN '도로 관리청' END,
                       CASE WHEN g % 7 <> 0 THEN TIMESTAMPTZ '2026-07-01 11:00+09' + make_interval(days => g % 5) END,
                       CASE WHEN g % 13 <> 0 THEN g * 1000 END, CASE WHEN g % 6 = 0 THEN 'APPLICABLE' END,
                       CASE WHEN g % 17 = 0 THEN now() END
                  FROM generate_series(1, 120) g
                """,
                """
                INSERT INTO bid_notice_user_publications (bid_notice_id, published_at)
                SELECT id, now() FROM bid_notices WHERE id % 11 <> 0
                """,
                """
                INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status)
                SELECT id, CASE WHEN bid_type = 'CONSTRUCTION' AND id % 2 = 0 THEN 'PUBLISHED' ELSE 'UNCHECKED' END FROM bid_notices
                """,
                "INSERT INTO bid_notice_a_values (bid_notice_id) SELECT id FROM bid_notices",
                """
                INSERT INTO bid_notice_base_amounts (bid_notice_id, scope, bid_classification_no, base_amount, source_input_at,
                                                     source_payload_id)
                SELECT id, 'NOTICE', NULL, id * 10, now(), 1 FROM bid_notices WHERE bid_type = 'CONSTRUCTION' AND id % 2 = 0
                """,
                """
                INSERT INTO bid_notice_base_amounts (bid_notice_id, scope, bid_classification_no, base_amount, source_input_at,
                                                     source_payload_id, deleted_at)
                SELECT id, 'CLASSIFICATION', c::text, id * 10 + c, now(), 1, CASE WHEN (id + c) % 7 = 0 THEN now() END
                  FROM bid_notices, generate_series(1, id % 4) c WHERE bid_type <> 'CONSTRUCTION'
                """,
                """
                INSERT INTO bid_notice_purchase_items (bid_notice_id, bid_clsfc_no, product_sequence_no, last_source_payload_id,
                                                       last_target_id, deleted_at)
                SELECT id, c, 1, 1, 1, CASE WHEN c = '99' THEN now() END
                  FROM bid_notices, unnest(ARRAY['2', '20', '99']) c WHERE bid_type <> 'CONSTRUCTION' AND id % 5 = 0
                """,
                """
                INSERT INTO bid_notice_results (id, bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_open_at, actual_open_at,
                                                successful_bid_amount, deleted_at)
                SELECT id * 100 + c * 10 + r, id, (ARRAY['1', '2', '10'])[c], '00' || r,
                       CASE WHEN r = 1 AND id % 9 = 1 THEN 'NOT_PUBLISHED'
                            ELSE (ARRAY['AWARDED', 'OPENED', 'UNSUCCESSFUL', 'REBID', 'AWARD_PENDING'])[(id + c) % 5 + 1] END,
                       CASE WHEN (id + c) % 6 <> 0 THEN TIMESTAMPTZ '2026-07-01 23:59:59+09' + make_interval(days => (id % 4)::int) END,
                       CASE WHEN (id + c) % 4 <> 0 THEN TIMESTAMPTZ '2026-07-02 00:00+09' + make_interval(days => (id % 3)::int) END,
                       CASE WHEN id % 3 <> 1 THEN id * c * 100 END, CASE WHEN r = 2 THEN now() END
                  FROM bid_notices, generate_series(1, 1 + id % 3) c, generate_series(0, 2) r
                 WHERE id % 8 <> 0 AND (r <> 1 OR id % 4 = 1 OR id % 9 = 1)
                """,
                """
                INSERT INTO bid_notice_result_participants (bid_result_id, opening_rank, participant_name, bid_rate, source_row_order,
                                                            last_source_payload_id, last_target_id, source_operation, deleted_at)
                SELECT r.id, p.rank, p.name || CASE WHEN r.id % 4 < 2 THEN ' 한빛' ELSE ' 가람' END, 80 + p.ord, p.ord, 1, 1,
                       'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT', CASE WHEN p.ord = 2 THEN now() END
                  FROM bid_notice_results r,
                       (VALUES (1, NULL, '순위 없음'), (2, '1', '삭제된 1순위'), (3, '1', '1순위'), (4, '1', '동점 1순위'), (5, '2', '2순위'))
                           p(ord, rank, name)
                 WHERE r.bid_notice_id % 10 <> 3
                """,
            )
    }
}
