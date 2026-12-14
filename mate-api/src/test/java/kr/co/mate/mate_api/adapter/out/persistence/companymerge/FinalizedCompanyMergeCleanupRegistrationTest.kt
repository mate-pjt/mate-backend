package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupDiscoveryPort
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.jooq.DSLContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class FinalizedCompanyMergeCleanupRegistrationTest : FinalizedCompanyMergeCleanupFixture() {
    @Autowired private lateinit var commands: CompanyMergeCommandPersistencePort

    @Autowired private lateinit var discovery: FinalizedCompanyMergeCleanupDiscoveryPort

    @Autowired private lateinit var registration: FinalizedCompanyMergeCleanupRegistrationWriter

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var dsl: DSLContext

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies,accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `신규 성공은 job을 한 번 저장하고 재요청은 성공 revision과 적용 결과를 보존한다`() {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val command = FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1, now)
        assertThat(commands.finalize(command)).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2))
        val before = snapshot()
        assertThat(commands.finalize(command.copy(now = now.plusMinutes(1)))).isEqualTo(CompanyMergePersistenceOutcome.Success(f.caseId, 2))
        assertThat(snapshot()).isEqualTo(before)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_merge_finalized_cleanup_jobs WHERE case_id=? AND source_company_id=?",
                Int::class.java,
                f.caseId,
                f.sourceCompanyId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `job 등록 DB 실패는 실제 설정 이전 소속 identity 성공 사건까지 모두 rollback한다`() {
        val f = insertCase(listOf("APPROVED_VIEWER"), "TRANSFER")
        jdbc.update("UPDATE companies SET preferred_bid_notice_amount_range='BELOW_100_MILLION' WHERE id=?", f.sourceCompanyId)
        val before = snapshot()
        jdbc.execute(
            "CREATE FUNCTION reject_finalized_job() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''forced registration failure''; END'",
        )
        jdbc.execute(
            "CREATE TRIGGER reject_finalized_job BEFORE INSERT ON company_merge_finalized_cleanup_jobs FOR EACH ROW EXECUTE FUNCTION reject_finalized_job()",
        )
        try {
            assertThatThrownBy {
                commands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1, now))
            }.isInstanceOf(RuntimeException::class.java).rootCause().hasMessageContaining("forced registration failure")
            assertThat(snapshot()).isEqualTo(before)
        } finally {
            jdbc.execute("DROP TRIGGER reject_finalized_job ON company_merge_finalized_cleanup_jobs")
            jdbc.execute("DROP FUNCTION reject_finalized_job()")
        }
    }

    @Test
    fun `등록은 같은 소유만 no-op이며 다른 소유와 transaction 밖 호출은 거절한다`() {
        val f = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val other = insertCase(listOf("APPROVED_VIEWER"), "SKIP")
        val tx = TransactionTemplate(transactionManager)
        assertThatThrownBy { registration.register(f.caseId, f.sourceCompanyId, now) }.isInstanceOf(RuntimeException::class.java)
        assertThat(tx.execute { registration.register(f.caseId, f.sourceCompanyId, now) }).isTrue()
        assertThat(tx.execute { registration.register(f.caseId, f.sourceCompanyId, now) }).isFalse()
        assertThatThrownBy {
            tx.execute { registration.register(other.caseId, f.sourceCompanyId, now) }
        }.isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy {
            tx.execute { registration.register(f.caseId, other.sourceCompanyId, now) }
        }.isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `과거 성공 두 탐색 경쟁은 중복 등록하지 않고 실패 후보 다음 batch도 전진한다`() {
        val fixtures = (1..3).map { insertCase(listOf("APPROVED_VIEWER"), "SKIP") }
        fixtures.forEach { f ->
            commands.finalize(FinalizeCompanyMergePersistenceCommand(f.reviewerAccountId, f.targetCompanyId, f.caseId, 1, now))
        }
        jdbc.execute("DELETE FROM company_merge_finalized_cleanup_jobs")
        jdbc.execute(
            "CREATE FUNCTION reject_first_finalized_job() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN IF NEW.case_id IN (${fixtures.take(
                2,
            ).joinToString { it.caseId.toString() }}) THEN RAISE EXCEPTION ''forced candidate failure''; END IF; RETURN NEW; END'",
        )
        jdbc.execute(
            "CREATE TRIGGER reject_first_finalized_job BEFORE INSERT ON company_merge_finalized_cleanup_jobs FOR EACH ROW EXECUTE FUNCTION reject_first_finalized_job()",
        )
        try {
            repeat(5) { discovery.discoverBatch(1, now) }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_finalized_cleanup_jobs", Int::class.java)).isEqualTo(1)
        } finally {
            jdbc.execute("DROP TRIGGER reject_first_finalized_job ON company_merge_finalized_cleanup_jobs")
            jdbc.execute("DROP FUNCTION reject_first_finalized_job()")
        }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map { pool.submit<Int> { discovery.discoverBatch(100, now) } }
            futures.forEach { it.get(20, TimeUnit.SECONDS) }
            repeat(2) { discovery.discoverBatch(100, now) }
            assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_finalized_cleanup_jobs", Int::class.java)).isEqualTo(3)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun independentDiscovery_twoCursorsWaitOnSameCandidate_registersOnlyOneJob() {
        val f = finalized()
        jdbc.execute("DELETE FROM company_merge_finalized_cleanup_jobs")
        val before = snapshot().filterKeys { it != "company_merge_finalized_cleanup_jobs" }
        val adapters = (1..2).map { FinalizedCompanyMergeCleanupDiscoveryAdapter(dsl, registration, transactionManager) }
        val pool = Executors.newFixedThreadPool(2)
        val futures = mutableListOf<java.util.concurrent.Future<Int>>()
        try {
            TransactionTemplate(transactionManager).executeWithoutResult {
                jdbc.queryForList("SELECT id FROM companies WHERE id IN (?,?) ORDER BY id FOR UPDATE", f.sourceCompanyId, f.targetCompanyId)
                adapters.forEach { adapter -> futures += pool.submit<Int> { adapter.discoverBatch(1, now) } }
                // 두 별도 cursor가 후보를 읽고 실제 회사 잠금에 도달한 뒤 해제해야 동일 후보 경쟁을 증명한다.
                // 잠금 소유 세션에서 두 대기자(직접 대기와 그 뒤의 대기)를 추적한다.
                await().pollInSameThread().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20)).untilAsserted {
                    assertThat(
                        jdbc.queryForObject(
                            """
                            WITH RECURSIVE blocked(pid) AS (
                                SELECT pg_backend_pid()
                                UNION
                                SELECT waiting.pid
                                FROM pg_locks waiting
                                JOIN blocked ON blocked.pid = ANY(pg_blocking_pids(waiting.pid))
                                WHERE NOT waiting.granted AND waiting.locktype IN ('tuple', 'transactionid')
                            )
                            SELECT count(DISTINCT held.pid)
                            FROM pg_locks held JOIN blocked USING (pid)
                            WHERE held.pid <> pg_backend_pid() AND held.granted
                              AND held.locktype = 'relation' AND held.relation = 'companies'::regclass
                              AND held.mode = 'RowShareLock'
                            """.trimIndent(),
                            Int::class.java,
                        ),
                    ).isEqualTo(2)
                }
            }
            assertThat(futures.map { it.get(20, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(1, 0)
            assertThat(
                jdbc.queryForMap("SELECT case_id,source_company_id,state FROM company_merge_finalized_cleanup_jobs"),
            ).containsEntry("case_id", f.caseId).containsEntry("source_company_id", f.sourceCompanyId).containsEntry("state", "PENDING")
            assertThat(snapshot().filterKeys { it != "company_merge_finalized_cleanup_jobs" }).isEqualTo(before)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun snapshot(): Map<String, List<Map<String, Any?>>> =
        listOf(
            "companies",
            "accounts",
            "company_memberships",
            "company_membership_permissions",
            "company_positions",
            "business_identities",
            "company_merge_cases",
            "company_merge_member_decisions",
            "company_merge_finalized_cleanup_jobs",
        ).associateWith { jdbc.queryForList("SELECT * FROM $it t ORDER BY to_jsonb(t)::text") }
}
