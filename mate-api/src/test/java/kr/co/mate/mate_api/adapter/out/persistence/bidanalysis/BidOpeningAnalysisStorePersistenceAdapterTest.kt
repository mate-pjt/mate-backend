package kr.co.mate.mate_api.adapter.out.persistence.bidanalysis

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.ABOVE_PLANNED_PRICE
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.BELOW_MINIMUM
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition.ELIGIBLE
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisProgress
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultChunk
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection.Changed
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection.Chunk
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand.Bidder
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand.Calculation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidOpeningAnalysisStorePersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidOpeningAnalysisStorePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        // 수집 원문·작업 행은 이 조회가 읽지 않으므로 이 transaction 안에서만 참조 검사를 끄고 넣는다.
        jdbc.execute("SET LOCAL session_replication_role = replica")
    }

    @Test
    fun `공개된 공고의 아직 계산하지 않은 개찰을 최근 것부터 정한 수만큼 찾는다`() {
        val old = insertOpening(openedAt = OPENED_AT.minusDays(1))
        val recent = insertOpening(openedAt = OPENED_AT)
        insertOpening(openedAt = OPENED_AT, isPublished = false)
        insertOpening(openedAt = null)
        insertOpening(openedAt = OPENED_AT.plusSeconds(1))
        insertOpening(openedAt = OPENED_AT, status = "NOT_PUBLISHED")
        val deleted = insertOpening(openedAt = OPENED_AT)
        jdbc.update("UPDATE bid_notice_results SET deleted_at = now() WHERE id = ?", deleted.bidResultId)

        assertThat(findDue().map { it.bidResultId }).containsExactly(recent.bidResultId, old.bidResultId)
        assertThat(findDue(limit = 1).map { it.bidResultId }).containsExactly(recent.bidResultId)
    }

    @Test
    fun `언제부터 바뀐 개찰만 볼지 정하면 그 전에 바뀐 회차는 찾지도 비우지도 않는다`() {
        val old = insertOpening(openedAt = OPENED_AT).bidResultId
        val changed = insertOpening(openedAt = OPENED_AT).bidResultId
        val changedAt = OPENED_AT.plusHours(1)
        jdbc.update("UPDATE bid_notice_results SET updated_at = ? WHERE id = ?", changedAt, changed)

        assertThat(findDue(Changed(changedAt, emptySet())).map { it.bidResultId }).containsExactly(changed)
        assertThat(findDue(Changed(changedAt.plusSeconds(1), emptySet()))).isEmpty()
        // 지난번에 실패한 회차는 결과가 언제 바뀌었든 함께 찾는다.
        assertThat(findDue(Changed(changedAt.plusSeconds(1), setOf(old))).map { it.bidResultId }).containsExactly(old)

        findDue().forEach { port.save(commandOf(it)) }
        jdbc.update("UPDATE bid_notice_results SET result_status = 'NOT_PUBLISHED'")
        port.clearWithdrawn(OPENED_AT, Changed(changedAt, emptySet()))
        assertThat(storedCalculations()[changed]).isEqualTo(CLEARED)
        assertThat(storedCalculations()[old]).startsWith("AVAILABLE")
        port.clearWithdrawn(OPENED_AT, ALL)
        assertThat(storedCalculations()[old]).isEqualTo(CLEARED)
    }

    @Test
    fun `번호로 나눈 묶음은 그 묶음의 회차만 찾고 비운다`() {
        val ids = List(3) { insertOpening(openedAt = OPENED_AT).bidResultId }.sorted()
        val before = ids.first() - 1

        assertThat(port.findNextChunk(before, size = 2)).isEqualTo(BidResultChunk(ids[1], resultCount = 2))
        assertThat(port.findNextChunk(ids[1], size = 2)).isEqualTo(BidResultChunk(ids[2], resultCount = 1))
        assertThat(port.findNextChunk(ids[2], size = 2)).isNull()
        val first = Chunk(before, ids[1])
        assertThat(findDue(first).map { it.bidResultId }).containsExactlyInAnyOrder(ids[0], ids[1])
        assertThat(findDue(first, limit = null)).hasSize(2)
        assertThat(findDue(Chunk(ids[1], ids[2])).map { it.bidResultId }).containsExactly(ids[2])

        findDue().forEach { port.save(commandOf(it)) }
        jdbc.update("UPDATE bid_notice_results SET result_status = 'NOT_PUBLISHED'")
        port.clearWithdrawn(OPENED_AT, first)
        assertThat(storedCalculations().filterValues { it == CLEARED }.keys).containsExactlyInAnyOrder(ids[0], ids[1])
    }

    @Test
    fun `확인한 곳은 마지막에 저장한 것만 남는다`() {
        assertThat(port.findProgress()).isNull()
        val progress = BidOpeningAnalysisProgress(OPENED_AT, LocalDate.parse("2026-12-25"), 3_000, isFullCheckDone = false, setOf(7, 8))
        port.saveProgress(progress)
        assertThat(port.findProgress()?.failedResultIds).containsExactlyInAnyOrder(7, 8)
        val next = progress.copy(changesCheckedAt = OPENED_AT.plusMinutes(10), isFullCheckDone = true, failedResultIds = emptySet())
        port.saveProgress(next)

        val stored = requireNotNull(port.findProgress())
        assertThat(stored.changesCheckedAt).isEqualTo(next.changesCheckedAt)
        assertThat(stored).isEqualTo(next.copy(changesCheckedAt = stored.changesCheckedAt))
    }

    @Test
    fun `발주기관은 수요기관을 먼저 쓰고, 한 시도 업체만 참가할 수 있을 때만 시도를 알려 준다`() {
        val opening = insertOpening(openedAt = OPENED_AT, demandAgency = "합성시 교육청")
        insertRegion(opening.bidNoticeId, regionId = DAEJEON, order = 1)

        val due = findDue().single()
        assertThat(due.bidNoticeId).isEqualTo(opening.bidNoticeId)
        assertThat(due.bidType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(due.agencyName).isEqualTo("합성시 교육청")
        assertThat(due.openedAt).isEqualTo(OPENED_AT)
        assertThat(due.regionName).isEqualTo("대전광역시")

        jdbc.update("UPDATE bid_notices SET demand_agency_name = '' WHERE id = ?", opening.bidNoticeId)
        insertRegion(opening.bidNoticeId, regionId = CHUNGNAM, order = 2)
        assertThat(findDue().single().agencyName).isEqualTo("합성시")
        assertThat(findDue().single().regionName).isNull()
        jdbc.update("UPDATE bid_notice_participation_region_current_items SET region_id = NULL WHERE display_order = 2")
        assertThat(findDue().single().regionName).isNull()
    }

    @Test
    fun `계산한 개찰은 나라장터 자료가 바뀌었을 때만 다시 고른다`() {
        val opening = insertOpening(openedAt = OPENED_AT)
        insertSourceState(opening.bidResultId, "GET_OPENG_RESULT_LIST_INFO_CNSTWK", updatedAt = OPENED_AT.plusHours(1))
        val due = findDue().single()
        assertThat(due.sourceUpdatedAt).isEqualTo(OPENED_AT.plusHours(1))

        port.save(commandOf(due))
        assertThat(findDue()).isEmpty()

        insertSourceState(opening.bidResultId, "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT", updatedAt = OPENED_AT.plusHours(2))
        assertThat(findDue().single().sourceUpdatedAt).isEqualTo(OPENED_AT.plusHours(2))
    }

    @Test
    fun `계산한 뒤에 저장된 자료는 적힌 시각이 이미 본 자료보다 앞서도 한 번 더 고른다`() {
        val opening = insertOpening(openedAt = OPENED_AT)
        insertSourceState(opening.bidResultId, "GET_OPENG_RESULT_LIST_INFO_CNSTWK", updatedAt = OPENED_AT.plusHours(1))
        saveDue()
        assertThat(findDue()).isEmpty()

        // 수집은 시작한 시각을 자료에 적고 나중에 저장한다. 얼마나 늦게 저장되든 가장 최근 시각은 그대로다.
        insertSourceState(opening.bidResultId, "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT", updatedAt = OPENED_AT.plusMinutes(50))
        assertThat(saveDue()).isEqualTo(OPENED_AT.plusHours(1))
        assertThat(findDue()).isEmpty()
        insertAValue(opening, updatedAt = OPENED_AT.plusMinutes(40))
        assertThat(saveDue()).isEqualTo(OPENED_AT.plusHours(1))
        assertThat(findDue()).isEmpty()
    }

    @Test
    fun `앞 회차의 재입찰 자료가 늦게 들어와 개찰 예정 시각만 채워진 회차도 다시 고른다`() {
        val opening = insertOpening(openedAt = null)
        jdbc.update("UPDATE bid_notices SET open_date = ?", OPENED_AT.minusDays(7))
        insertSourceState(opening.bidResultId, "GET_SCSBID_LIST_STTUS_CNSTWK", updatedAt = OPENED_AT.plusHours(1))
        saveDue()
        assertThat(findDue()).isEmpty()

        // 재입찰 자료는 수집 상태를 앞 회차에만 남기고, 이 회차는 행만 바꾼다.
        jdbc.update(
            "UPDATE bid_notice_results SET planned_open_at = ?, updated_at = ?",
            OPENED_AT.minusDays(1),
            OPENED_AT.plusMinutes(50),
        )
        assertThat(findDue().single().openedAt).isEqualTo(OPENED_AT.minusDays(1))
        saveDue()
        assertThat(findDue()).isEmpty()
    }

    @Test
    fun `자료의 버전을 남기기 전에 계산해 둔 개찰은 한 번 다시 고른다`() {
        insertOpening(openedAt = OPENED_AT)
        saveDue()
        jdbc.update("UPDATE bid_opening_analyses SET source_version = NULL")

        saveDue()
        assertThat(findDue()).isEmpty()
    }

    @Test
    fun `순공사원가 계산을 고치기 전에 저장한 개찰은 순공사원가가 있는 것만 한 번 다시 고른다`() {
        insertOpening(openedAt = OPENED_AT)
        val withPlannedCost = insertOpening(openedAt = OPENED_AT).bidResultId
        jdbc.update("UPDATE bid_notice_results SET planned_price_pure_construction_cost = 95000000 WHERE id = ?", withPlannedCost)
        // 계산은 기초금액에 실린 순공사원가를 먼저 쓴다. 저장된 시각은 0으로 두어 아래에서 더하지 않는다.
        val withBaseCost = insertOpening(openedAt = OPENED_AT)
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amounts
                (bid_notice_id, scope, base_amount, pure_construction_cost, source_input_at, source_payload_id, updated_at)
            VALUES (?, 'NOTICE', 100000000, 95000000, now(), 1, to_timestamp(0))
            """,
            withBaseCost.bidNoticeId,
        )
        findDue().forEach { port.save(commandOf(it)) }
        assertThat(findDue()).isEmpty()

        // 고치기 전에는 자료가 저장된 시각만 더했다.
        jdbc.update(
            """
            UPDATE bid_opening_analyses a SET source_version = extract(epoch FROM n.updated_at) + extract(epoch FROM r.updated_at)
            FROM bid_notice_results r JOIN bid_notices n ON n.id = r.bid_notice_id WHERE r.id = a.bid_result_id
            """,
        )

        assertThat(findDue().map { it.bidResultId }).containsExactlyInAnyOrder(withPlannedCost, withBaseCost.bidResultId)
    }

    @Test
    fun `미공개로 돌아가거나 지워지거나 개찰일시가 앞날로 바뀐 회차는 AI 채점만 남기고 비우며, 되돌아오면 다시 고른다`() {
        val opening = insertOpening(openedAt = OPENED_AT)
        val other = insertOpening(openedAt = OPENED_AT)
        findDue().forEach { port.save(commandOf(it)) }
        jdbc.update(
            """
            INSERT INTO bid_opening_forecast_outcomes
                (bid_result_id, bid_rate, bid_amount, position, combination_count, same_amount_count, evaluated_at)
            VALUES (?, 1000000, 1000, 'ELIGIBLE', 364, 1, now())
            """,
            opening.bidResultId,
        )
        val calculated = storedCalculations()

        for ((table, withdraw, restore) in WITHDRAWALS) {
            val id = if (table == "bid_notices") opening.bidNoticeId else opening.bidResultId
            jdbc.update("UPDATE $table SET $withdraw WHERE id = ?", id)
            // 참조 검사를 꺼 두면 회차를 지워도 딸린 채점이 남으므로, 비우는 동안만 켠다.
            jdbc.execute("SET LOCAL session_replication_role = origin")
            port.clearWithdrawn(OPENED_AT, ALL)
            jdbc.execute("SET LOCAL session_replication_role = replica")
            assertThat(storedCalculations()[other.bidResultId]).isEqualTo(calculated[other.bidResultId])
            assertThat(storedCalculations()[opening.bidResultId]).isEqualTo(CLEARED)
            assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_opening_forecast_outcomes", Int::class.java)).isEqualTo(1)
            assertThat(findDue()).isEmpty()

            jdbc.update("UPDATE $table SET $restore WHERE id = ?", id)
            val due = findDue().single()
            assertThat(due.bidResultId).isEqualTo(opening.bidResultId)
            port.save(commandOf(due))
            assertThat(storedCalculations()).isEqualTo(calculated)
        }
    }

    @Test
    fun `계산에 쓰는 공고 조건, 기초금액, A값이 바뀌어도 다시 고른다`() {
        val opening = insertOpening(openedAt = OPENED_AT)
        port.save(commandOf(findDue().single(), BidOpeningAnalysisStatus.A_VALUE_UNKNOWN, calculation = null))
        assertThat(findDue()).isEmpty()

        insertAValue(opening, updatedAt = OPENED_AT.plusHours(1))
        assertThat(saveDue()).isEqualTo(OPENED_AT.plusHours(1))
        // 관리자가 구성 항목을 승인하면 항목만 바뀌고 A값 표의 시각은 그대로다.
        jdbc.update(
            """
            INSERT INTO bid_notice_a_value_components
                (a_value_id, component_definition_id, amount, included, source_payload_id, source_operation, source_at, source_item_index,
                 updated_at)
            SELECT id, 1, 1000, TRUE, 1, 'A_VALUE', now(), 0, ? FROM bid_notice_a_values
            """,
            OPENED_AT.plusHours(2),
        )
        assertThat(saveDue()).isEqualTo(OPENED_AT.plusHours(2))
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amounts (bid_notice_id, scope, base_amount, source_input_at, source_payload_id, updated_at)
            VALUES (?, 'NOTICE', 1000, now(), 1, ?)
            """,
            opening.bidNoticeId,
            OPENED_AT.plusHours(3),
        )
        assertThat(saveDue()).isEqualTo(OPENED_AT.plusHours(3))
        jdbc.update("UPDATE bid_notices SET lower_bound_rate = 89.745, updated_at = ?", OPENED_AT.plusHours(4))
        assertThat(saveDue()).isEqualTo(OPENED_AT.plusHours(4))
        assertThat(findDue()).isEmpty()
    }

    @Test
    fun `업체마다의 결과를 같은 순서의 배열로 저장하고 다시 계산하면 덮어쓴다`() {
        insertOpening(openedAt = OPENED_AT)
        val due = findDue().single()
        port.save(commandOf(due.copy(regionName = "대전광역시")))

        val row = analysisRow()
        assertThat(row["status"]).isEqualTo("AVAILABLE")
        assertThat(row["region_name"]).isEqualTo("대전광역시")
        assertThat(row["company_count"]).isEqualTo(4)
        assertThat(row["names"]).isEqualTo("가,나,다")
        assertThat(row["bidder_ids"].toString()).endsWith(",NULL}")
        assertThat(row["opening_ranks"]).hasToString("{NULL,1,2,NULL}")
        // 잘못 입력한 큰 금액은 정수의 끝값으로 모은다.
        assertThat(row["bid_rates"]).hasToString("{989999,1000000,1000001,2147483647}")
        assertThat(row["combination_counts"]).hasToString("{1001,364,0,0}")
        assertThat(row["same_amount_counts"]).hasToString("{1,1,1,1}")
        assertThat(row["below_minimum_count"]).isEqualTo(1)
        assertThat(row["above_planned_price_count"]).isEqualTo(1)
        assertThat(row["base_amount"] as BigDecimal).isEqualByComparingTo("1000")
        assertThat(row["a_value"] as BigDecimal).isEqualByComparingTo("42")
        assertThat(row["planned_price_rate"]).isEqualTo(1_002_818)
        assertThat(row["reserve_price_range"].toString()).isEqualTo("3")
        assertThat(row["drawn_numbers"]).hasToString("{1,2,3,4}")
        assertThat(row["agency"]).isEqualTo("합성시")

        port.save(commandOf(due, BidOpeningAnalysisStatus.RESULT_MISMATCH, calculation = null))

        val overwritten = analysisRow()
        assertThat(overwritten["status"]).isEqualTo("RESULT_MISMATCH")
        assertThat(overwritten["names"]).isEqualTo("가,나,다")
        // 참가 지역이 여러 시도로 정정되면 이 개찰의 시도도 지운다.
        assertThat(overwritten["region_name"]).isNull()
        assertThat(overwritten["bid_rates"]).isNull()
        assertThat(overwritten["below_minimum_count"]).isNull()
    }

    @Test
    fun `업체의 상호는 저장한 순서와 관계없이 상호를 알려 준 가장 최근 개찰을 따른다`() {
        insertOpening(openedAt = OPENED_AT)
        val due = findDue().single()

        fun save(
            openedAt: OffsetDateTime,
            companyName: String?,
        ): String? {
            port.save(commandOf(due.copy(openedAt = openedAt), bidders = listOf(Bidder(BUSINESS_NUMBER, companyName))))
            return jdbc.queryForObject("SELECT company_name FROM bid_opening_bidders", String::class.java)
        }

        // 상호가 비어 있어도 업체로 등록해 두고, 나중에 알게 되면 붙인다.
        assertThat(save(OPENED_AT, companyName = null)).isNull()
        assertThat(analysisRow()["bidder_ids"].toString()).doesNotContain("NULL")
        assertThat(save(OPENED_AT.minusDays(9), "옛 상호")).isEqualTo("옛 상호")
        assertThat(save(OPENED_AT.minusDays(8), "새 상호")).isEqualTo("새 상호")
        assertThat(save(OPENED_AT.minusDays(10), "더 옛 상호")).isEqualTo("새 상호")
        assertThat(save(OPENED_AT, companyName = null)).isEqualTo("새 상호")
        // 같은 개찰의 상호가 정정되면 다시 저장할 때 따라간다.
        assertThat(save(OPENED_AT.minusDays(8), "고친 상호")).isEqualTo("고친 상호")
    }

    @Test
    fun `참여 업체가 만 곳을 넘어도 한 번에 저장한다`() {
        insertOpening(openedAt = OPENED_AT)
        val bidders = (1..12_000).map { Bidder(it.toString().padStart(10, '0'), "업체 $it") }

        port.save(commandOf(findDue().single(), BidOpeningAnalysisStatus.A_VALUE_UNKNOWN, bidders, calculation = null))

        assertThat(jdbc.queryForObject("SELECT array_position(bidder_ids, NULL) FROM bid_opening_analyses", Int::class.java)).isNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_opening_bidders", Int::class.java)).isEqualTo(12_000)
    }

    private fun findDue(
        selection: BidResultSelection = ALL,
        limit: Int? = 10,
    ) = port.findDue(OPENED_AT, selection, limit)

    /** 회차마다 저장한 상태, 업체 수, 참여 업체와 값이 있는 계산 열의 수 */
    private fun storedCalculations(): Map<Long, String> =
        jdbc
            .query(
                """
                SELECT bid_result_id,
                       concat_ws(' ', status, company_count, bidder_ids, num_nonnulls(opening_ranks, bid_rates, combination_counts,
                           same_amount_counts, below_minimum_count, above_planned_price_count, base_amount, a_value,
                           planned_price_rate, reserve_price_range, drawn_numbers))
                FROM bid_opening_analyses
                """,
            ) { row, _ -> row.getLong(1) to row.getString(2) }
            .toMap()

    /** @return 다시 고른 개찰을 저장하고, 그때 본 자료의 갱신 시각 */
    private fun saveDue(): OffsetDateTime {
        val due = findDue().single()
        port.save(commandOf(due))
        return due.sourceUpdatedAt
    }

    private fun commandOf(
        opening: DueBidOpeningReadModel,
        status: BidOpeningAnalysisStatus = BidOpeningAnalysisStatus.AVAILABLE,
        bidders: List<Bidder> = BIDDERS,
        calculation: Calculation? = CALCULATION.copy(companies = CALCULATION.companies.take(bidders.size)),
    ) = BidOpeningAnalysisSaveCommand(opening, status, bidders, calculation, ANALYZED_AT)

    private fun analysisRow(): Map<String, Any?> =
        jdbc.queryForMap(
            """
            SELECT analysis.*, agency.name AS agency,
                   (SELECT string_agg(bidder.company_name, ',' ORDER BY item.position)
                    FROM unnest(analysis.bidder_ids) WITH ORDINALITY AS item(id, position)
                    JOIN bid_opening_bidders bidder ON bidder.id = item.id) AS names
            FROM bid_opening_analyses analysis JOIN bid_opening_agencies agency ON agency.id = analysis.agency_id
            """,
        )

    private fun insertOpening(
        openedAt: OffsetDateTime?,
        isPublished: Boolean = true,
        demandAgency: String? = null,
        status: String = "OPENED",
    ): Opening {
        val noticeId =
            id(
                """
                INSERT INTO bid_notices
                    (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, demand_agency_name, order_agency_name, updated_at)
                VALUES (left(gen_random_uuid()::text, 20), '000', '개찰 저장', 'CONSTRUCTION', 'NORMAL', ?, '합성시', ?) RETURNING id
                """,
                demandAgency,
                OPENED_AT.minusDays(5),
            )
        if (isPublished) jdbc.update("INSERT INTO bid_notice_user_publications (bid_notice_id, published_at) VALUES (?, now())", noticeId)
        val resultId =
            id(
                """
                INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status, actual_open_at, updated_at)
                VALUES (?, '1', '000', ?, ?, ?) RETURNING id
                """,
                noticeId,
                status,
                openedAt,
                OPENED_AT.plusMinutes(5),
            )
        return Opening(noticeId, resultId)
    }

    private fun insertRegion(
        noticeId: Long,
        regionId: Long,
        order: Int,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_participation_region_current_items
                (bid_notice_id, region_id, source_payload_id, raw_region_name, mapping_status, display_order)
            VALUES (?, ?, 1, ?, 'MATCHED_EXACT', ?)
            """,
            noticeId,
            regionId,
            "합성 지역 $order",
            order,
        )
    }

    private fun insertAValue(
        opening: Opening,
        updatedAt: OffsetDateTime,
    ) {
        jdbc.update(
            "INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, updated_at) VALUES (?, 'PUBLISHED', ?)",
            opening.bidNoticeId,
            updatedAt,
        )
    }

    private fun insertSourceState(
        resultId: Long,
        operation: String,
        updatedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_source_states
                (bid_result_id, source_operation, observation_status, source_version_at, content_fingerprint, observed_at,
                 source_payload_id, updated_at)
            VALUES (?, ?, 'HAS_ROWS', now(), repeat('0', 64), now(), 1, ?)
            """,
            resultId,
            operation,
            updatedAt,
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class Opening(
        val bidNoticeId: Long,
        val bidResultId: Long,
    )

    private companion object {
        /** 모든 회차를 한 묶음으로 본다. */
        private val ALL = Chunk(after = 0, upTo = Long.MAX_VALUE)
        const val DAEJEON = 12L
        const val CHUNGNAM = 18L
        const val BUSINESS_NUMBER = "9990000001"

        /** 비운 회차의 [storedCalculations] */
        const val CLEARED = "PARTICIPANT_MISSING 0 {} 0"
        private val OPENED_AT = OffsetDateTime.parse("2026-12-20T02:00:00Z")
        private val ANALYZED_AT = OffsetDateTime.parse("2026-12-21T02:00:00Z")

        /** 표, 볼 수 없게 되는 변경, 되돌리는 변경 */
        private val WITHDRAWALS =
            listOf(
                Triple("bid_notice_results", "result_status = 'NOT_PUBLISHED'", "result_status = 'OPENED'"),
                Triple("bid_notice_results", "deleted_at = now()", "deleted_at = NULL"),
                Triple("bid_notice_results", "actual_open_at = '2026-12-20T02:00:01Z'", "actual_open_at = '2026-12-20T02:00:00Z'"),
                Triple("bid_notices", "deleted_at = now()", "deleted_at = NULL"),
            )

        /** 사업자번호를 모르는 업체도 자리는 차지한다. */
        private val BIDDERS =
            listOf(Bidder(BUSINESS_NUMBER, "가"), Bidder("9990000002", "나"), Bidder("9990000003", "다"), Bidder(null, "라"))
        private val CALCULATION =
            Calculation(
                baseAmount = BigDecimal("1000"),
                aValue = BigDecimal("42"),
                plannedPriceRate = BigDecimal("100.2818"),
                reservePriceRange = 3,
                drawnNumbers = listOf(1, 2, 3, 4),
                companies =
                    listOf(
                        companyOf("98.9999", BELOW_MINIMUM, openingRank = null, combinationCount = 1001),
                        companyOf("100", ELIGIBLE, openingRank = 1, combinationCount = 364),
                        companyOf("100.0001", ELIGIBLE, openingRank = 2, combinationCount = 0),
                        companyOf("9999999", ABOVE_PLANNED_PRICE, openingRank = null, combinationCount = 0),
                    ),
            )

        private fun companyOf(
            bidRate: String,
            position: BidAmountPosition,
            openingRank: Int?,
            combinationCount: Int,
        ) = BidOpeningCompanyResult(
            openingRank = openingRank,
            bidderId = null,
            companyName = null,
            ceoName = null,
            bidAmount = BigDecimal.ONE,
            bidRate = BigDecimal(bidRate),
            position = position,
            belowMinimumOrder = null,
            combinationCount = combinationCount,
            sameAmountCompanyCount = 1,
            firstPlaceProbability = BigDecimal.ZERO,
            averageMultiple = BigDecimal.ZERO,
            resultRemark = null,
        )
    }
}
