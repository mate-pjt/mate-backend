package kr.co.mate.mate_api.application.service.bid.collectioncoverage

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCoverageQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScopePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageScopeOrigin
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageQueryStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraCoverageQueryIntegrationTest {
    @Autowired private lateinit var create: NaraCollectionRunCreateUseCase

    @Autowired private lateinit var query: NaraCoverageQueryUseCase

    @Autowired private lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired private lateinit var failure: NaraCollectionRunOperationFailureUseCase

    @Autowired private lateinit var worker: NaraSourcePayloadJobCoordinator

    @Autowired private lateinit var scopes: NaraCoverageManagedScopePort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    // 수동 worker·실제 DB 검증은 유지하고 TRUNCATE와 경합하는 자율 복구 조회만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler
    private val start = OffsetDateTime.parse("2026-09-08T15:00:00Z")
    private val date = LocalDate.parse("2026-09-09")
    private val source = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK
    private val registered = NaraCollectionCoverageGroupCommand(source, NaraBidNoticeQueryType.REGISTERED_AT)
    private val changed = registered.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
    private val json = JsonMapper.builder().build()
    private val operation = NaraCollectionRunOperation.BID_NOTICE_LIST
    private val selection = NaraCoverageQuery(date, date, BidType.CONSTRUCTION)

    @BeforeEach fun clean() {
        jdbc.execute(
            "TRUNCATE TABLE nara_collection_coverage_managed_scopes, nara_collection_runs, nara_source_payload_processing_jobs, bid_notices RESTART IDENTITY CASCADE",
        )
    }

    @Test fun `failed actual run retains processed group evidence while missing group stays missing`() {
        val run = create.create(command("partial", listOf(registered, changed))).collectionRunId
        accept(run, "registered")
        worker.process(
            jdbc.queryForObject("SELECT id FROM nara_source_payload_processing_jobs WHERE request_key='registered'", Long::class.java)!!,
        )
        failure.fail(NaraCollectionRunOperationFailureCommand(run, operation, "SOURCE_FAILED", "원천 응답 실패"))
        val day = query.getDay(selection)
        assertThat(day.evidence).hasSize(1)
        assertThat(day.evidence.single().runId).isEqualTo(run)
        assertThat(day.evidence.single().totalCount).isZero()
        val slot = day.slots.first()
        assertThat(slot.coverageStatus).isEqualTo(NaraCoverageQueryStatus.PARTIAL)
        assertThat(
            slot.groups
                .first {
                    it.group.queryType == NaraBidNoticeQueryType.REGISTERED_AT
                }.coverageStatus,
        ).isEqualTo(NaraCoverageQueryStatus.VERIFIED)
        assertThat(
            slot.groups
                .first {
                    it.group.queryType == NaraBidNoticeQueryType.CHANGED_AT
                }.coverageStatus,
        ).isEqualTo(NaraCoverageQueryStatus.MISSING)
        assertThat(slot.groups.map { it.latestAttempt!!.status }).containsOnly(NaraCollectionRunStatus.FAILED)
        assertThat(
            query
                .getRange(selection)
                .days
                .single()
                .listCoverage.coveredDurationSeconds,
        ).isEqualTo(1800)
    }

    @Test fun `backfill acceptance records only selected group and duplicate preserves first scope`() {
        val command = command("scope", listOf(registered))
        val run = create.create(command).collectionRunId
        val acceptedAt = jdbc.queryForObject("SELECT accepted_at FROM nara_collection_coverage_managed_scopes", OffsetDateTime::class.java)
        assertThat(create.create(command).duplicate).isTrue()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_managed_scopes", Int::class.java)).isOne()
        assertThat(
            jdbc.queryForObject("SELECT origin_key FROM nara_collection_coverage_managed_scopes", String::class.java),
        ).isEqualTo(run.toString())
        assertThat(
            jdbc.queryForObject("SELECT accepted_at FROM nara_collection_coverage_managed_scopes", OffsetDateTime::class.java),
        ).isEqualTo(acceptedAt)
        val groups =
            query
                .getDay(selection)
                .slots
                .first()
                .groups
        assertThat(
            groups
                .first {
                    it.group.queryType == NaraBidNoticeQueryType.CHANGED_AT
                }.coverageStatus,
        ).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
        assertThat(
            query
                .getDay(NaraCoverageQuery(date, date, BidType.GOODS))
                .slots
                .first()
                .coverageStatus,
        ).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
    }

    @Test fun `scope registration rolls back with acceptance transaction and changed duplicate conflicts`() {
        val group = NaraCollectionCoverageGroup(source, NaraBidNoticeQueryType.REGISTERED_AT)
        val interval = NaraCoverageInterval(start.toInstant(), start.plusMinutes(30).toInstant())
        val tx = TransactionTemplate(transactionManager)
        assertThrows<IllegalStateException> {
            tx.executeWithoutResult {
                scopes.registerManagedScope(NaraCoverageScopeOrigin.BACKFILL_REQUEST, "request", interval, setOf(group), start.toInstant())
                error("rollback fixture")
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_managed_scopes", Int::class.java)).isZero()
        tx.executeWithoutResult {
            scopes.registerManagedScope(NaraCoverageScopeOrigin.BACKFILL_REQUEST, "request", interval, setOf(group), start.toInstant())
        }
        val error =
            assertThrows<MateException> {
                tx.executeWithoutResult {
                    scopes.registerManagedScope(
                        NaraCoverageScopeOrigin.BACKFILL_REQUEST,
                        "request",
                        interval.copy(endExclusive = start.plusHours(1).toInstant()),
                        setOf(group),
                        start.plusHours(1).toInstant(),
                    )
                }
            }
        assertThat(error.errorCode).isEqualTo(NaraCollectionCoverageErrorCode.SCOPE_CONFLICT)
        assertThat(query.getDay(selection).slots[1].coverageStatus).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
    }

    @Test fun `legacy known group is an unverified attempt and never expands to all groups`() {
        val run = create.create(command("legacy", listOf(registered)).copy(coverage = null)).collectionRunId
        accept(run, "legacy-page")
        val day = query.getDay(selection)
        val registeredGroup =
            day.slots
                .first()
                .groups
                .first { it.group.queryType == NaraBidNoticeQueryType.REGISTERED_AT }
        val changedGroup =
            day.slots
                .first()
                .groups
                .first { it.group.queryType == NaraBidNoticeQueryType.CHANGED_AT }
        assertThat(day.evidence).isEmpty()
        assertThat(registeredGroup.latestAttempt).isNull()
        assertThat(registeredGroup.unverifiedAttempt!!.runId).isEqualTo(run)
        assertThat(changedGroup.unverifiedAttempt).isNull()
        assertThat(day.slots.first().activeAttemptCount).isOne()
        assertThat(day.slots.first().coverageStatus).isEqualTo(NaraCoverageQueryStatus.NOT_APPLICABLE)
    }

    @Test fun `scope limit plus one rejects the query without truncation`() {
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_managed_scopes
            (origin_kind,origin_key,source_operation,query_type,window_start,window_end_exclusive,accepted_at)
            SELECT 'BACKFILL_REQUEST', 'bulk-' || n, 'GET_BID_PBLANC_LIST_INFO_CNSTWK','REGISTERED_AT',
                   '2026-09-08 15:00:00Z'::timestamptz,'2026-09-08 15:30:00Z'::timestamptz,'2026-09-08 16:00:00Z'::timestamptz
            FROM generate_series(1,10001) n
            """.trimIndent(),
        )
        assertThat(
            assertThrows<MateException> {
                query.getDay(selection)
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED)
    }

    @Test fun `verification and attempt limits each reject whole query`() {
        bulkStrictRuns()
        assertThat(
            assertThrows<MateException> {
                query.getDay(selection)
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED)
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_verifications(collection_run_id,source_operation,query_type,verified_at,page_count,total_count)
            SELECT collection_run_id,source_operation,query_type,'2026-09-08 16:00:00Z'::timestamptz,1,0 FROM nara_collection_coverage_groups
            """.trimIndent(),
        )
        assertThat(
            assertThrows<MateException> {
                query.getDay(selection)
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED)
    }

    private fun command(
        key: String,
        groups: List<NaraCollectionCoverageGroupCommand>,
    ) = NaraCollectionRunCreateCommand(
        key,
        NaraCollectionMode.BACKFILL,
        start,
        start.plusMinutes(30).minusSeconds(1),
        listOf(operation),
        NaraCollectionCoveragePlanCommand(1, start, start.plusMinutes(30), 2, groups),
    )

    private fun accept(
        run: Long,
        key: String,
    ) {
        ingest.ingest(
            BidNoticeListSourcePayloadIngestCommand(
                "NARA",
                source,
                SourceCollectionMode.BACKFILL,
                key,
                json.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":2,"inqryBgnDt":"202609090000","inqryEndDt":"202609090029"}"""),
                json.readTree("""{"response":{"header":{"resultCode":"03"}}}"""),
                start.plusHours(1),
                run,
                operation,
            ),
        )
    }

    private fun bulkStrictRuns() {
        jdbc.execute(
            """
            INSERT INTO nara_collection_runs(collection_run_key,collection_mode,window_start,window_end,status,started_at,created_at,updated_at)
            SELECT 'bulk-' || n,'INCREMENTAL','2026-09-08 15:00:00Z'::timestamptz,'2026-09-08 15:29:59Z'::timestamptz,
                   'RUNNING','2026-09-08 16:00:00Z'::timestamptz,'2026-09-08 16:00:00Z'::timestamptz,'2026-09-08 16:00:00Z'::timestamptz
            FROM generate_series(1,10001) n
            """.trimIndent(),
        )
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_plans(collection_run_id,version,window_start,window_end_exclusive,page_size)
            SELECT id,1,window_start,window_end + interval '1 second',2 FROM nara_collection_runs
            """.trimIndent(),
        )
        jdbc.execute(
            """
            INSERT INTO nara_collection_coverage_groups(collection_run_id,source_operation,query_type)
            SELECT id,'GET_BID_PBLANC_LIST_INFO_CNSTWK','REGISTERED_AT' FROM nara_collection_runs
            """.trimIndent(),
        )
    }
}
