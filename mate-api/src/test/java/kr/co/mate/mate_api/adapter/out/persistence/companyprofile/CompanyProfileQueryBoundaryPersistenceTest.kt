package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import org.assertj.core.api.Assertions.assertThat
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
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileQueryBoundaryPersistenceTest {
    @Autowired
    private lateinit var capabilityAdapter: CompanyConstructionCapabilityQueryPersistenceAdapter

    @Autowired
    private lateinit var certificationAdapter: CompanyPublicCertificationQueryPersistenceAdapter

    @Autowired
    private lateinit var performanceAdapter: CompanyPublicProcurementPerformanceQueryPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `current capability는 active 0원과 nullable year 및 NUMERIC20을 보존하고 inactive를 제외한다`() {
        val companyId = insertCompany("8611111111")
        val accountId = insertAccount()
        insertManualCapability(companyId, accountId, "zero-source", "0", null, active = true)
        insertManualCapability(companyId, accountId, "large-source", CAPABILITY_AMOUNT, 2025, active = true)
        insertManualCapability(companyId, accountId, "inactive-source", "700", 2024, active = false)

        val values =
            capabilityAdapter.findEntries(
                CompanyConstructionCapabilityReadQuery(companyId, null, null, 501),
            )

        assertThat(values).hasSize(2)
        assertThat(values).allMatch { it.version == 1L }
        assertThat(values.map { it.amountKrw }).containsExactlyInAnyOrder(BigDecimal.ZERO, BigDecimal(CAPABILITY_AMOUNT))
        assertThat(values.single { it.amountKrw.signum() == 0 }.assessmentYear).isNull()
        assertThat(values).noneMatch { it.assessmentSubjectName == "inactive-source" }
    }

    @Test
    fun `certification current는 inactive와 다른 회사 row를 제외한다`() {
        val companyId = insertCompany("8622222222")
        val otherCompanyId = insertCompany("8633333333")
        val accountId = insertAccount()
        insertManualCertification(companyId, accountId, "WOMEN_OWNED", "YES", active = true)
        insertManualCertification(companyId, accountId, "DISABLED_OWNED", "NO", active = false)
        insertManualCertification(otherCompanyId, accountId, "SOCIAL_ENTERPRISE", "YES", active = true)

        val values = certificationAdapter.findActive(companyId, 4)

        val value = values.single()
        assertThat(value.type).isEqualTo(ProcurementCompanyCertificationType.WOMEN_OWNED)
        assertThat(value.status).isEqualTo(CompanyProfileCertificationStatus.YES)
        assertThat(value.version).isEqualTo(1L)
    }

    @Test
    fun `performance는 큰 NUMERIC을 exact 보존하고 현재 조회에서 제외된 이력과 무관한 행을 숨긴다`() {
        val companyId = insertCompany("8644444444")
        val otherCompanyId = insertCompany("8655555555")
        val accountId = insertAccount()
        insertPerformance(companyId, accountId, 2026, "CURRENT_YTD", LocalDate.of(2026, 8, 31), PERFORMANCE_COUNT, PERFORMANCE_AMOUNT)
        val detachedObservationId =
            insertPerformance(companyId, accountId, 2025, "COMPLETED_YEAR", LocalDate.of(2025, 12, 31), "8", "80")
        jdbc.update(
            "UPDATE company_procurement_performance_observations SET detached_at=? WHERE id=?",
            NOW.plusMinutes(1),
            detachedObservationId,
        )
        insertNoData(companyId, accountId, 2025)
        insertUnreferencedObservation(companyId, accountId, 2024)
        insertPerformance(otherCompanyId, accountId, 2023, "COMPLETED_YEAR", LocalDate.of(2023, 12, 31), "3", "30")

        val values =
            performanceAdapter.findLatestByYear(
                CompanyPublicProcurementPerformanceReadQuery(companyId, 2026, 2023, 2026, 11),
            )

        val value = values.single()
        assertThat(value.basisYear).isEqualTo(2026)
        assertThat(value.periodType).isEqualTo(PublicProcurementPerformancePeriodType.CURRENT_YTD)
        assertThat(value.constructionContractCount).isEqualByComparingTo(PERFORMANCE_COUNT)
        assertThat(value.constructionContractAmountKrw).isEqualByComparingTo(PERFORMANCE_AMOUNT)
    }

    private fun insertManualCapability(
        companyId: Long,
        accountId: Long,
        sourceName: String,
        amount: String,
        assessmentYear: Int?,
        active: Boolean,
    ) {
        val deactivatedAt = if (active) null else NOW.plusMinutes(1)
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entries
                (id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,
                 amount_krw,assessment_year,representative_license,value_source,version,is_active,
                 confirmed_by_account_id,confirmed_at,deactivated_at,created_at,updated_at)
            VALUES (?,?,?,?,?,?::numeric,?,FALSE,'ADMIN_MANUAL',1,?,?,?,?,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            companyId,
            industryId(),
            sourceName,
            sourceName,
            amount,
            assessmentYear,
            active,
            accountId,
            NOW,
            deactivatedAt,
            NOW,
            deactivatedAt ?: NOW,
        )
    }

    private fun insertManualCertification(
        companyId: Long,
        accountId: Long,
        type: String,
        status: String,
        active: Boolean,
    ) {
        val deactivatedAt = if (active) null else NOW.plusMinutes(1)
        jdbc.update(
            """
            INSERT INTO company_public_certification_values
                (id,company_id,certification_type,certification_status,value_source,version,is_active,
                 confirmed_by_account_id,confirmed_at,deactivated_at,created_at,updated_at)
            VALUES (?,?,?,?,'ADMIN_MANUAL',1,?,?,?,?,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            companyId,
            type,
            status,
            active,
            accountId,
            NOW,
            deactivatedAt,
            NOW,
            deactivatedAt ?: NOW,
        )
    }

    private fun insertPerformance(
        companyId: Long,
        accountId: Long,
        basisYear: Int,
        type: String,
        periodEnd: LocalDate,
        count: String,
        amount: String,
    ): UUID {
        val source = insertStep(companyId, accountId, "SUCCESS")
        val observationId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,
                 link_system_name,construction_contract_count,construction_contract_amount,observed_at,created_at)
            VALUES (?,?,?,?,?,?,make_date(?,1,1),?,'전체',?::numeric,?::numeric,?,?)
            """.trimIndent(),
            observationId,
            companyId,
            source.runId,
            source.stepId,
            basisYear,
            type,
            basisYear,
            periodEnd,
            count,
            amount,
            NOW,
            NOW,
        )
        insertPeriodResult(source, basisYear, type, periodEnd, "SUCCESS", observationId)
        return observationId
    }

    private fun insertNoData(
        companyId: Long,
        accountId: Long,
        basisYear: Int,
    ) {
        val source = insertStep(companyId, accountId, "NO_DATA")
        insertPeriodResult(source, basisYear, "COMPLETED_YEAR", LocalDate.of(basisYear, 12, 31), "NO_DATA", null)
    }

    private fun insertUnreferencedObservation(
        companyId: Long,
        accountId: Long,
        basisYear: Int,
    ) {
        val source = insertStep(companyId, accountId, "SUCCESS")
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,
                 link_system_name,construction_contract_count,construction_contract_amount,observed_at,created_at)
            VALUES (?,?,?,?,?,'COMPLETED_YEAR',make_date(?,1,1),make_date(?,12,31),'전체',4,40,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            companyId,
            source.runId,
            source.stepId,
            basisYear,
            basisYear,
            basisYear,
            NOW,
            NOW,
        )
    }

    private fun insertPeriodResult(
        source: StepSource,
        basisYear: Int,
        type: String,
        periodEnd: LocalDate,
        status: String,
        observationId: UUID?,
    ) {
        jdbc.update(
            """
            INSERT INTO company_procurement_performance_period_results
                (id,run_id,step_id,period_ordinal,basis_year,period_type,period_start,period_end,status,
                 last_attempt_no,acquisition_mode,resolved_observation_id,resolved_at,version,created_at,updated_at)
            VALUES (?,?,?, ?,?,?,make_date(?,1,1),?, ?,1,'FRESH',?,?,1,?,?)
            """.trimIndent(),
            UUID.randomUUID(),
            source.runId,
            source.stepId,
            if (type == "CURRENT_YTD") 0 else 1,
            basisYear,
            type,
            basisYear,
            periodEnd,
            status,
            observationId,
            NOW,
            NOW,
            NOW,
        )
    }

    private fun insertStep(
        companyId: Long,
        accountId: Long,
        status: String,
    ): StepSource {
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,
                 started_at,completed_at,created_at,updated_at)
            VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at)
            VALUES (?,?,'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE',?,1,?,?,?,?)
            """.trimIndent(),
            stepId,
            runId,
            status,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        return StepSource(runId, stepId)
    }

    private fun insertCompany(businessNumber: String): Long {
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) " +
                "VALUES (?,'UNVERIFIED',?,?) ON CONFLICT (business_number) DO NOTHING",
            businessNumber,
            NOW,
            NOW,
        )
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type,company_name,business_number,representative_name,verification_status)
                VALUES ('CONSTRUCTION','query-boundary',?,'representative','LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "query-boundary-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun industryId(): Long = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))

    private data class StepSource(
        val runId: UUID,
        val stepId: UUID,
    )

    private companion object {
        const val CAPABILITY_AMOUNT = "99999999999999999999"
        const val PERFORMANCE_COUNT = "9999999999999999999999999"
        const val PERFORMANCE_AMOUNT = "999999999999999999999999999999"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
    }
}
