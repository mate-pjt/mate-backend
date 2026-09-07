package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRowSource
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidateQuery
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCards
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.conf.ParamType
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class MatchedBidEmailCandidatePersistenceAdapterTest {
    @Autowired private lateinit var adapter: MatchedBidEmailCandidatePersistenceAdapter

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var source: BidNoticeClassificationRowSource

    @Autowired private lateinit var mapper: ObjectMapper

    @Test
    fun `후보 밖 이력이 많은 실제 쿼리의 집계 범위를 검산하고 추천 분류를 공고별로 묶는다`() {
        val prefix = UUID.randomUUID().toString().take(8)
        jdbc.update(
            """
            INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,bid_end_date)
            SELECT ? || lpad(n::text,5,'0'), '000', '격리 검증 공고', 'GOODS', 'NORMAL', '2026-09-08T00:00:00Z'::timestamptz
            FROM generate_series(1,2000) AS n
            """.trimIndent(),
            prefix,
        )
        val ids = jdbc.queryForList("SELECT id FROM bid_notices WHERE bid_ntce_no LIKE ? ORDER BY id", Long::class.java, "$prefix%")
        jdbc.update(
            """
            INSERT INTO bid_notice_results(bid_notice_id,bid_clsfc_no,rbid_no,result_status)
            SELECT id, c::text, '000', 'NOT_PUBLISHED'
            FROM bid_notices CROSS JOIN generate_series(1,5) AS c WHERE bid_ntce_no LIKE ?
            """.trimIndent(),
            "$prefix%",
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_user_publications(bid_notice_id,published_at,first_available_at)
            SELECT id, '2026-09-05T23:00:00Z'::timestamptz, '2026-09-05T23:00:00Z'::timestamptz
            FROM bid_notices WHERE bid_ntce_no LIKE ?
            """.trimIndent(),
            "$prefix%",
        )
        jdbc.execute("ANALYZE bid_notices")
        jdbc.execute("ANALYZE bid_notice_results")
        jdbc.execute("ANALYZE bid_notice_user_publications")
        val query =
            MatchedBidEmailCandidateQuery(ids.take(4).toSet(), PersonalBidNoticeFilter.empty(), Instant.parse("2026-09-06T00:00:00Z"))
        val rows = adapter.find(query)
        assertThat(rows).hasSize(20)
        val cards = MatchedBidEmailCards.group(rows)
        assertThat(cards.map { it.bidNoticeId }).containsExactlyElementsOf(ids.take(4))
        assertThat(cards).allSatisfy { assertThat(it.classifications.map { c -> c.bidClsfcNo }).containsExactly("1", "2", "3", "4", "5") }
        val full = source.create()
        val scoped = source.create(query.bidNoticeIds)
        assertThat(dsl.selectFrom(scoped.table).fetchMaps())
            .containsExactlyInAnyOrderElementsOf(dsl.selectFrom(full.table).where(full.bidNoticeId.`in`(query.bidNoticeIds)).fetchMaps())
        // 실행계획에는 격리 fixture의 ID와 상수 조건만 담긴다. 실제 계정 필터나 개인정보는 출력하지 않는다.
        val sql = adapter.select(query).getSQL(ParamType.INLINED)
        val plan = dsl.fetch("EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT) $sql").map { it.get(0, String::class.java) }
        println("MAT178 candidate scope: selectedNotices=4, fixtureNotices=2000, resultObservations=10000\n" + plan.joinToString("\n"))
        val json =
            mapper.readTree(
                dsl
                    .fetch("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $sql")
                    .first()
                    .get(0)
                    .toString(),
            )
        val nodes = planNodes(requireNotNull(json.get(0).get("Plan")))
        val resultReads = nodes.filter { it.get("Relation Name")?.stringValue() == "bid_notice_results" }
        assertThat(resultReads).isNotEmpty
        // 특정 planner 노드나 실행 ms 대신 실제 원천에서 검사한 범위를 제한한다. 필터로 버린 행도 읽은 행에 포함한다.
        assertThat(resultReads).allSatisfy {
            val examined = requireNotNull(it.get("Actual Rows")).doubleValue() + (it.get("Rows Removed by Filter")?.doubleValue() ?: 0.0)
            val loops = requireNotNull(it.get("Actual Loops")).doubleValue()
            // 진행 상태의 correlated 조회는 공고별 분류 행에서 반복될 수 있다. 한 실행 입력과 전체 반복량을 함께 검사한다.
            assertThat(examined).isLessThanOrEqualTo(20.0)
            assertThat(examined * loops).isLessThanOrEqualTo(100.0)
        }
        assertThat(nodes.maxOf { it.get("Actual Rows")?.doubleValue() ?: 0.0 }).isLessThanOrEqualTo(20.0)
        val sourceWork =
            nodes.filter { it.has("Relation Name") }.map {
                val rowsRead = it.get("Actual Rows").doubleValue() + (it.get("Rows Removed by Filter")?.doubleValue() ?: 0.0)
                "${it.get(
                    "Relation Name",
                ).stringValue()}: rows=$rowsRead loops=${it.get(
                    "Actual Loops",
                ).doubleValue()} total=${rowsRead * it.get("Actual Loops").doubleValue()}"
            }
        println("MAT178 scoped source work\n" + sourceWork.joinToString("\n"))
        // 특정 planner 노드 이름 대신 분류 ID를 묶는 의미와 입력량을 검사한다.
        val classificationGroups =
            nodes.filter { node ->
                val keys =
                    node
                        .get("Group Key")
                        ?.toList()
                        .orEmpty()
                        .map { it.stringValue() }
                keys.any { it.contains("bid_notice_id") } && keys.any { it.contains("bid_clsfc_no") }
            }
        assertThat(classificationGroups).isNotEmpty
        assertThat(classificationGroups).allSatisfy { group ->
            assertThat(group.get("Actual Rows").doubleValue()).isLessThanOrEqualTo(20.0)
            assertThat(group.get("Plans").toList().sumOf { it.get("Actual Rows").doubleValue() }).isLessThanOrEqualTo(20.0)
        }
    }

    @Test
    fun `빈 후보는 전체 공고 조회로 바뀌지 않는다`() {
        assertThat(adapter.find(MatchedBidEmailCandidateQuery(emptySet(), PersonalBidNoticeFilter.empty(), Instant.EPOCH))).isEmpty()
        assertThrows<IllegalArgumentException> { source.create(emptySet()) }
    }

    private fun planNodes(node: JsonNode): List<JsonNode> =
        listOf(node) +
            node
                .get("Plans")
                ?.toList()
                .orEmpty()
                .flatMap(::planNodes)
}
