package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportStepSourceResult
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileEnrichmentStepExecution
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompleteCompanyProfileEnrichmentStepService
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.global.exception.CompanyProfileEnrichmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyProfileEnrichmentLifecyclePersistenceTest {
    @Autowired
    private lateinit var createUseCase: CreateCompanyProfileAdminRefreshRunUseCase

    @Autowired
    private lateinit var createConnectionUseCase: CreateAccountBusinessConnectionUseCase

    @Autowired
    private lateinit var connectionPersistencePort: AccountBusinessConnectionPersistencePort

    @Autowired
    private lateinit var transactionService: CompleteCompanyProfileEnrichmentStepService

    @Autowired
    private lateinit var queryPort: CompanyProfileEnrichmentQueryPort

    @Autowired
    private lateinit var reportStepSourcePort: ProcurementCompanyReportStepSourcePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun clearEnrichmentRuns() {
        jdbc.update("DELETE FROM company_profile_enrichment_run_requests")
        jdbc.update("DELETE FROM company_profile_enrichment_steps")
        jdbc.update("DELETE FROM company_profile_enrichment_runs")
    }

    @Test
    fun `서로 다른 ADMIN의 동시 refresh는 active run 하나와 account별 ledger를 만든다`() {
        val companyId = insertCompany()
        val adminA = insertAdmin(companyId)
        val adminB = insertAdmin(companyId)
        val sharedAccountScopedKey = UUID.randomUUID()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(adminA, adminB).map { accountId ->
                    pool.submit(
                        Callable {
                            start.await()
                            createUseCase.create(
                                CreateCompanyProfileAdminRefreshRunCommand(
                                    accountId = accountId,
                                    companyId = companyId,
                                    idempotencyKey = sharedAccountScopedKey,
                                ),
                            )
                        },
                    )
                }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results.map { it.id }.toSet()).hasSize(1)
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM company_profile_enrichment_run_requests WHERE run_id=?",
                    Long::class.java,
                    results.first().id,
                ),
            ).isEqualTo(2)
            assertThat(
                jdbc.queryForObject(
                    "SELECT count(*) FROM company_profile_enrichment_runs WHERE company_id=? AND status IN ('PENDING','RUNNING')",
                    Long::class.java,
                    companyId,
                ),
            ).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `같은 account key가 소속 변경 뒤 다른 회사 요청에 쓰이면 409 conflict다`() {
        val firstCompanyId = insertCompany()
        val secondCompanyId = insertCompany()
        val accountId = insertAdmin(firstCompanyId)
        val key = UUID.randomUUID()
        createUseCase.create(CreateCompanyProfileAdminRefreshRunCommand(accountId, firstCompanyId, key))
        val changedAt = OffsetDateTime.now()
        jdbc.update(
            """
            UPDATE company_memberships
            SET status='REMOVED', ended_at=?, ended_by_account_id=?, updated_at=?
            WHERE account_id=? AND status='ACTIVE'
            """.trimIndent(),
            changedAt,
            accountId,
            changedAt,
            accountId,
        )
        jdbc.insertCompanyMembershipFixture(
            accountId,
            secondCompanyId,
            "ADMIN",
            "ACTIVE",
            changedAt,
        )

        assertThatThrownBy {
            createUseCase.create(CreateCompanyProfileAdminRefreshRunCommand(accountId, secondCompanyId, key))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyProfileEnrichmentErrorCode.IDEMPOTENCY_CONFLICT)
        }
    }

    @Test
    fun `동시 claim은 서로 다른 step만 처리하고 run을 RUNNING으로 시작한다`() {
        val companyId = insertCompany()
        val run = createUseCase.create(CreateCompanyProfileAdminRefreshRunCommand(insertAdmin(companyId), companyId, UUID.randomUUID()))
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures =
                List(2) {
                    pool.submit(
                        Callable {
                            start.await()
                            transactionService.claimNext(UUID.randomUUID())
                        },
                    )
                }
            start.countDown()
            val claims = futures.mapNotNull { it.get() }

            assertThat(claims).hasSizeBetween(1, 2)
            assertThat(claims.map(CompanyProfileEnrichmentStepClaim::stepId)).doesNotHaveDuplicates()
            assertThat(claims.map(CompanyProfileEnrichmentStepClaim::type)).doesNotHaveDuplicates()
            val processingRows =
                jdbc.queryForList(
                    "SELECT id,attempt_count,lease_owner,lease_until FROM company_profile_enrichment_steps " +
                        "WHERE run_id=? AND status='PROCESSING'",
                    run.id,
                )
            assertThat(processingRows).hasSize(claims.size)
            assertThat(processingRows.map { it["id"] })
                .containsExactlyInAnyOrderElementsOf(claims.map(CompanyProfileEnrichmentStepClaim::stepId))
            val claimsByStepId = claims.associateBy(CompanyProfileEnrichmentStepClaim::stepId)
            assertThat(processingRows).allSatisfy { row ->
                val claim = requireNotNull(claimsByStepId[row["id"]])
                assertThat(row["attempt_count"]).isEqualTo(claim.attemptCount)
                assertThat(row["lease_owner"]).isEqualTo(claim.leaseOwner)
                assertThat(row["lease_until"]).isNotNull()
            }
            assertThat(queryPort.findRun(run.id)?.status?.name).isEqualTo("RUNNING")
            assertThat(queryPort.findRun(run.id)?.startedAt).isNotNull()
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `expired step result는 apply 전에 거절되고 recovery 뒤 old fence도 거절된다`() {
        val companyId = insertCompany()
        val run = createUseCase.create(CreateCompanyProfileAdminRefreshRunCommand(insertAdmin(companyId), companyId, UUID.randomUUID()))
        val claim = requireNotNull(transactionService.claimNext(UUID.randomUUID()))
        jdbc.update(
            """
            UPDATE company_profile_enrichment_steps
            SET lease_until=last_attempt_started_at + INTERVAL '1 millisecond'
            WHERE id=?
            """.trimIndent(),
            claim.stepId,
        )

        assertThat(
            transactionService.complete(
                claim,
                CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
            ),
        ).isFalse()
        assertThat(jdbc.queryForObject("SELECT status FROM company_profile_enrichment_steps WHERE id=?", String::class.java, claim.stepId))
            .isEqualTo("PROCESSING")

        assertThat(transactionService.recoverOneExpired()).isTrue()
        assertThat(
            transactionService.complete(
                claim,
                CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
            ),
        ).isFalse()
        assertThat(jdbc.queryForObject("SELECT status FROM company_profile_enrichment_steps WHERE id=?", String::class.java, claim.stepId))
            .isEqualTo("TRANSIENT_FAILURE")
        assertThat(queryPort.findRun(run.id)?.completedSteps).isZero()
    }

    @Test
    fun `attempt 4 expired recovery는 step terminal과 run progress 3을 같은 transaction으로 확정한다`() {
        val companyId = insertCompany()
        val accountId = insertAdmin(companyId)
        val runId = insertAttemptFourRun(accountId, companyId)

        assertThat(transactionService.recoverOneExpired()).isTrue()

        assertThat(
            jdbc.queryForMap(
                "SELECT status, completed_steps FROM company_profile_enrichment_runs WHERE id=?",
                runId,
            ),
        ).containsEntry("status", "COMPLETED").containsEntry("completed_steps", 3)
        assertThat(
            jdbc.queryForMap(
                "SELECT status, last_failure_category FROM company_profile_enrichment_steps WHERE run_id=? AND step_type='G2B_CAPABILITY_REPORT'",
                runId,
            ),
        ).containsEntry("status", "PERMANENT_FAILURE")
            .containsEntry("last_failure_category", "PROCESSING_TIMEOUT")
    }

    @Test
    fun `joined polling read는 concurrent completion 중에도 run progress와 terminal step 수가 일치한다`() {
        val companyId = insertCompany()
        val run = createUseCase.create(CreateCompanyProfileAdminRefreshRunCommand(insertAdmin(companyId), companyId, UUID.randomUUID()))
        val claim = requireNotNull(transactionService.claimNext(UUID.randomUUID()))
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val writer =
                pool.submit {
                    start.await()
                    transactionService.complete(
                        claim,
                        CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
                    )
                }
            val reader =
                pool.submit(
                    Callable {
                        start.await()
                        List(200) { requireNotNull(queryPort.findRun(run.id)) }
                    },
                )
            start.countDown()
            writer.get()
            reader.get().forEach { read ->
                assertThat(read.completedSteps).isEqualTo(read.steps.count { it.status.terminal })
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `exact report company의 세 UNKNOWN certification은 usable observation이다`() {
        val companyId = insertCompany()
        val run = createUseCase.create(CreateCompanyProfileAdminRefreshRunCommand(insertAdmin(companyId), companyId, UUID.randomUUID()))
        val businessNumber =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT business_number FROM companies WHERE id=?",
                    String::class.java,
                    companyId,
                ),
            )
        val snapshotId = insertLatestProcessedSnapshot()
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO procurement_company_report_companies(snapshot_id, business_number, created_at)
                    VALUES (?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    OffsetDateTime.now(),
                ),
            )
        listOf("WOMEN_OWNED", "DISABLED_OWNED", "SOCIAL_ENTERPRISE").forEach { type ->
            jdbc.update(
                """
                INSERT INTO procurement_company_certification_observations
                    (report_company_id, source_row_number, certification_type, raw_value, normalized_status, created_at)
                VALUES (?, 1, ?, '', 'UNKNOWN', ?)
                """.trimIndent(),
                reportCompanyId,
                type,
                OffsetDateTime.now(),
            )
        }
        val result =
            reportStepSourcePort.find(
                CompanyProfileEnrichmentStepClaim(
                    stepId = UUID.randomUUID(),
                    runId = run.id,
                    type = CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT,
                    attemptCount = 1,
                    leaseOwner = UUID.randomUUID(),
                    triggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
                    accountBusinessConnectionId = null,
                    companyId = companyId,
                ),
            )

        assertThat(result).isEqualTo(ProcurementCompanyReportStepSourceResult.Usable(snapshotId))
    }

    @Test
    fun `signup cancellation은 세 step을 terminal 처리하고 late result apply를 버린다`() {
        val accountId = insertAccount()
        val connection =
            createConnectionUseCase.create(
                CreateAccountBusinessConnectionCommand(accountId, UUID.randomUUID(), nextBusinessNumber()),
            )
        val claim = requireNotNull(transactionService.claimNext(UUID.randomUUID()))

        connectionPersistencePort.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(accountId, OffsetDateTime.now()))
        assertThat(
            transactionService.complete(
                claim,
                CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
            ),
        ).isFalse()
        val read = requireNotNull(queryPort.findRun(connection.enrichmentRun.id))
        assertThat(read.status.name).isEqualTo("CANCELLED")
        assertThat(read.completedSteps).isEqualTo(3)
        assertThat(read.steps).allMatch { it.status == CompanyProfileEnrichmentStepStatus.CANCELLED }
    }

    private fun insertAttemptFourRun(
        accountId: Long,
        companyId: Long,
    ): UUID {
        val runId = UUID.randomUUID()
        val createdAt = OffsetDateTime.now().minusMinutes(2)
        val startedAt = createdAt.plusSeconds(1)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, company_id, requested_by_account_id, trigger_type, status, total_steps,
                 completed_steps, started_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ADMIN_REFRESH', 'RUNNING', 3, 2, ?, ?, ?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            startedAt,
            createdAt,
            startedAt,
        )
        insertTerminalStep(runId, "NARA_REGISTERED_INDUSTRIES", "SUCCESS", startedAt.plusSeconds(1))
        insertTerminalStep(runId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "NO_DATA", startedAt.plusSeconds(2))
        val attemptStarted = OffsetDateTime.now().minusSeconds(10)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, lease_owner, lease_until,
                 last_attempt_started_at, created_at, updated_at)
            VALUES (?, ?, 'G2B_CAPABILITY_REPORT', 'PROCESSING', 4, ?, ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            UUID.randomUUID(),
            attemptStarted.plusSeconds(1),
            attemptStarted,
            createdAt,
            attemptStarted,
        )
        return runId
    }

    private fun insertTerminalStep(
        runId: UUID,
        type: String,
        status: String,
        completedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, last_attempt_started_at,
                 completed_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            type,
            status,
            completedAt.minusSeconds(1),
            completedAt,
            completedAt.minusSeconds(2),
            completedAt,
        )
    }

    private fun insertAdmin(companyId: Long): Long {
        val accountId = insertAccount()
        val now = OffsetDateTime.now()
        jdbc.insertCompanyMembershipFixture(
            accountId,
            companyId,
            "ADMIN",
            "ACTIVE",
            now,
        )
        return accountId
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "lifecycle-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertLatestProcessedSnapshot(): UUID {
        val snapshotId = UUID.randomUUID()
        val now = OffsetDateTime.now()
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, failure_row_count, duplicate_row_count, company_count,
                 uploaded_at, processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', 'UI-ADOAAA-010R', '2099-12-31', 'synthetic.tsv', ?, 'PROCESSED',
                    1, 1, 0, 0, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            snapshotId.toString().replace("-", "").padEnd(64, '0'),
            now.minusSeconds(2),
            now.minusSeconds(1),
            now,
            now.minusSeconds(2),
            now,
        )
        return snapshotId
    }

    private fun insertCompany(): Long {
        val businessNumber = nextBusinessNumber()
        val now = OffsetDateTime.now()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            now,
            now,
        )
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', 'worker-lifecycle', ?, 'representative', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )
    }

    private fun nextBusinessNumber(): String {
        val base =
            UUID
                .randomUUID()
                .mostSignificantBits
                .toULong()
                .toString()
                .takeLast(9)
                .padStart(9, '1')
        return base + ((10 - checksum(base)) % 10)
    }

    private fun checksum(base: String): Int {
        val weights = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)
        val sum = base.indices.sumOf { (base[it] - '0') * weights[it] }
        return (sum + ((base[8] - '0') * 5 / 10)) % 10
    }
}
