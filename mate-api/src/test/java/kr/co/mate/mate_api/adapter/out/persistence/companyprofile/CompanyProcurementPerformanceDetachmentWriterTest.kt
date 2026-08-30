package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyProcurementPerformanceDetachmentWriterTest {
    @Autowired
    private lateinit var writer: CompanyProcurementPerformanceDetachmentWriter

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @AfterEach
    fun cleanFixtures() {
        val runScope =
            "SELECT id FROM company_profile_enrichment_runs WHERE requested_by_account_id IN " +
                "(SELECT id FROM accounts WHERE email LIKE 'performance-detachment-%')"
        jdbc.update("DELETE FROM company_procurement_performance_period_results WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_procurement_performance_observations WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_steps WHERE run_id IN ($runScope)")
        jdbc.update("DELETE FROM company_profile_enrichment_runs WHERE id IN ($runScope)")
        jdbc.update(
            "DELETE FROM business_identities WHERE business_number IN " +
                "(SELECT business_number FROM companies WHERE company_name='performance-detachment')",
        )
        jdbc.update("DELETE FROM companies WHERE company_name='performance-detachment'")
        jdbc.update("DELETE FROM accounts WHERE email LIKE 'performance-detachment-%'")
    }

    @Test
    fun `현재 회사 관측만 한 번 제외하고 회사 연결과 과거 값 및 기간 결과를 보존한다`() {
        val companyId = insertCompany()
        val source = insertSource(companyId)
        val firstId = highUuid()
        val secondId = lowUuid()
        insertObservation(source, companyId, firstId, 0, 2026, withPeriodResult = true)
        insertObservation(source, companyId, secondId, 1, 2025, withPeriodResult = true)
        val otherCompanyId = insertCompany()
        val otherSource = insertSource(otherCompanyId)
        val otherId = insertObservation(otherSource, otherCompanyId, UUID.randomUUID(), 0, 2026)
        val unownedSource = insertSource(insertCompany())
        val unownedId = insertObservation(unownedSource, null, UUID.randomUUID(), 0, 2026)
        val targetIds = listOf(firstId, secondId)
        val observationsBefore = observationRows(targetIds)
        val periodsBefore = periodRows(targetIds)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        val results =
            try {
                val tasks =
                    List(2) {
                        executor.submit(
                            Callable {
                                ready.countDown()
                                start.await()
                                detach(companyId, OffsetDateTime.now(ZoneOffset.UTC))
                            },
                        )
                    }
                ready.await()
                start.countDown()
                tasks.map { it.get() }
            } finally {
                executor.shutdownNow()
            }

        assertThat(results).containsExactlyInAnyOrder(
            CompanyProcurementPerformanceDetachmentWriteResult(2),
            CompanyProcurementPerformanceDetachmentWriteResult(0),
        )
        assertThat(detach(companyId, OffsetDateTime.now(ZoneOffset.UTC).plusSeconds(1)))
            .isEqualTo(CompanyProcurementPerformanceDetachmentWriteResult(0))
        assertThat(observationRows(targetIds).map { it - "detached_at" })
            .isEqualTo(observationsBefore.map { it - "detached_at" })
        assertThat(periodRows(targetIds)).isEqualTo(periodsBefore)
        assertThat(detachedCount(targetIds)).isEqualTo(2)
        assertThat(detachedCount(listOf(otherId, unownedId))).isZero()
        assertThat(ownerIds(targetIds)).containsOnly(companyId)
    }

    private fun detach(
        companyId: Long,
        detachedAt: OffsetDateTime,
    ): CompanyProcurementPerformanceDetachmentWriteResult =
        requireNotNull(transactionTemplate.execute { writer.detachCurrent(dsl, companyId, detachedAt) })

    private fun insertCompany(): Long {
        val businessNumber = randomBusinessNumber()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?)",
            businessNumber,
            NOW,
            NOW,
        )
        return requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION','performance-detachment',?,'대표','LEGACY') RETURNING id",
                Long::class.java,
                businessNumber,
            ),
        )
    }

    private fun insertSource(companyId: Long): Source {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                    Long::class.java,
                    "performance-detachment-${UUID.randomUUID()}@example.com",
                ),
            )
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status," +
                "total_steps,completed_steps,started_at,completed_at,created_at,updated_at) " +
                "VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)",
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count," +
                "last_attempt_started_at,completed_at,created_at,updated_at) " +
                "VALUES (?,?,'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE','SUCCESS',1,?,?,?,?)",
            stepId,
            runId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        return Source(runId, stepId)
    }

    private fun insertObservation(
        source: Source,
        companyId: Long?,
        observationId: UUID,
        ordinal: Int,
        year: Int,
        withPeriodResult: Boolean = false,
    ): UUID {
        val periodType = if (ordinal == 0) "CURRENT_YTD" else "COMPLETED_YEAR"
        val periodStart = LocalDate.of(year, 1, 1)
        val periodEnd = if (ordinal == 0) LocalDate.of(year, 8, 31) else LocalDate.of(year, 12, 31)
        jdbc.update(
            "INSERT INTO company_procurement_performance_observations(id,company_id,run_id,step_id,basis_year," +
                "period_type,period_start,period_end,link_system_name,construction_contract_count," +
                "construction_contract_amount,observed_at,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
            observationId,
            companyId,
            source.runId,
            source.stepId,
            year,
            periodType,
            periodStart,
            periodEnd,
            "원본 연계 시스템",
            ordinal + 2,
            (ordinal + 1) * 1000,
            NOW,
            NOW,
        )
        if (withPeriodResult) {
            jdbc.update(
                "INSERT INTO company_procurement_performance_period_results(id,run_id,step_id,period_ordinal,basis_year," +
                    "period_type,period_start,period_end,status,last_attempt_no,acquisition_mode,resolved_observation_id," +
                    "resolved_at,version,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,'SUCCESS',1,'FRESH',?,?,1,?,?)",
                UUID.randomUUID(),
                source.runId,
                source.stepId,
                ordinal,
                year,
                periodType,
                periodStart,
                periodEnd,
                observationId,
                NOW,
                NOW,
                NOW,
            )
        }
        return observationId
    }

    private fun observationRows(ids: List<UUID>): List<Map<String, Any?>> =
        jdbc.queryForList(
            "SELECT id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,link_system_name," +
                "construction_contract_count,construction_contract_amount,observed_at,created_at,detached_at " +
                "FROM company_procurement_performance_observations WHERE id IN (${ids.joinToString { "?" }}) ORDER BY id",
            *ids.toTypedArray(),
        )

    private fun periodRows(ids: List<UUID>): List<Map<String, Any?>> =
        jdbc.queryForList(
            "SELECT id,run_id,step_id,period_ordinal,basis_year,period_type,period_start,period_end,status," +
                "acquisition_mode,resolved_observation_id,version FROM company_procurement_performance_period_results " +
                "WHERE resolved_observation_id IN (${ids.joinToString { "?" }}) ORDER BY id",
            *ids.toTypedArray(),
        )

    private fun detachedCount(ids: List<UUID>): Long =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_procurement_performance_observations " +
                    "WHERE id IN (${ids.joinToString { "?" }}) AND detached_at IS NOT NULL",
                Long::class.java,
                *ids.toTypedArray(),
            ),
        )

    private fun ownerIds(ids: List<UUID>): List<Long> =
        jdbc.queryForList(
            "SELECT company_id FROM company_procurement_performance_observations " +
                "WHERE id IN (${ids.joinToString { "?" }}) ORDER BY id",
            Long::class.java,
            *ids.toTypedArray(),
        )

    private fun lowUuid(): UUID = UUID.fromString("00000000-0000-0000-0000-${randomHex(12)}")

    private fun highUuid(): UUID = UUID.fromString("ffffffff-ffff-ffff-ffff-${randomHex(12)}")

    private fun randomHex(length: Int): String =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .take(length)

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '7')
            .take(10)

    private data class Source(
        val runId: UUID,
        val stepId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)
    }
}
