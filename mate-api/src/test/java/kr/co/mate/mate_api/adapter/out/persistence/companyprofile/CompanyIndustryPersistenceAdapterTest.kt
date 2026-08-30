package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryObservationReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryObservationWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyIndustryObservationsCommand
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryResolutionStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyIndustryPersistenceAdapterTest {
    @Autowired
    private lateinit var observationWritePort: CompanyIndustryObservationWritePort

    @Autowired
    private lateinit var observationReadPort: CompanyIndustryObservationReadPort

    @Autowired
    private lateinit var reportProposalPort: CompanyProfileReportProposalPersistencePort

    @Autowired
    private lateinit var industryProposalPort: CompanyIndustryProposalPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    @Transactional
    fun `frozen signup read는 completed signup과 successful NARA step만 반환한다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId)
        val completedSignup = insertEnrichmentRun(accountId, connectionId = connectionId, completed = true)
        val runningAccountId = insertAccount()
        val runningSignup =
            insertEnrichmentRun(
                runningAccountId,
                connectionId = insertConnection(runningAccountId),
                completed = false,
            )
        val companyId = insertCompany()
        val completedAdmin = insertEnrichmentRun(accountId, companyId = companyId, completed = true)

        listOf(completedSignup, runningSignup, completedAdmin).forEach { fixture -> insertObservation(fixture) }

        assertThat(observationReadPort.findSuccessfulRun(completedSignup.runId)).hasSize(1)
        assertThat(observationReadPort.findSuccessfulRun(runningSignup.runId)).isEmpty()
        assertThat(observationReadPort.findSuccessfulRun(completedAdmin.runId)).isEmpty()
    }

    @Test
    @Transactional
    fun `report와 NARA pending query와 supersession은 서로의 field scope를 변경하지 않는다`() {
        val companyId = insertCompany()
        val accountId = insertAccount()
        val naraRun = insertPendingAdminNaraRun(accountId, companyId)
        val reportSnapshot = insertProcessedSnapshot()
        val supersedingSnapshot = insertProcessedSnapshot()
        val reportItemId = insertReportPendingRemove(companyId, reportSnapshot)
        val naraItemId = insertNaraPendingRemove(companyId, naraRun)
        val now = NOW.plusSeconds(10)

        val reportPending = reportProposalPort.findPendingForUpdate(companyId)
        val industryPending = industryProposalPort.findPendingForUpdate(companyId)

        assertThat(reportPending.map { it.id }).containsExactly(reportItemId)
        assertThat(industryPending.map { it.id }).containsExactly(naraItemId)

        reportProposalPort.supersedeBySnapshot(reportPending, supersedingSnapshot, now)
        assertThat(itemStatus(reportItemId)).isEqualTo("SUPERSEDED")
        assertThat(itemStatus(naraItemId)).isEqualTo("PENDING")

        industryProposalPort.supersedeByRun(industryPending, naraRun.runId, now)
        assertThat(itemStatus(naraItemId)).isEqualTo("SUPERSEDED")
        assertThat(
            jdbc.queryForObject(
                "SELECT superseded_by_snapshot_id FROM company_profile_change_proposal_items WHERE id=?",
                UUID::class.java,
                reportItemId,
            ),
        ).isEqualTo(supersedingSnapshot)
    }

    private fun insertObservation(fixture: RunFixture) {
        observationWritePort.insertAll(
            InsertCompanyIndustryObservationsCommand(
                runId = fixture.runId,
                stepId = fixture.naraStepId,
                observedAt = NOW,
                createdAt = NOW,
                observations =
                    listOf(
                        CompanyIndustryObservationCandidate(
                            registrationOrder = 1,
                            rawCode = "4989",
                            rawName = "지반조성ㆍ포장공사업",
                            representative = true,
                            normalizedSourceName = "지반조성포장공사업",
                            resolutionStatus = CompanyIndustryResolutionStatus.RESOLVED,
                            resolutionKind = IndustryReferenceMatchMethod.CURRENT_CODE,
                            matchedIndustryId = industryId("4989"),
                            mappingId = null,
                        ),
                    ),
            ),
        )
    }

    private fun insertEnrichmentRun(
        accountId: Long,
        connectionId: UUID? = null,
        companyId: Long? = null,
        completed: Boolean,
    ): RunFixture {
        val runId = UUID.randomUUID()
        val naraStepId = UUID.randomUUID()
        val trigger = if (connectionId != null) "SIGNUP" else "ADMIN_REFRESH"
        val status = if (completed) "COMPLETED" else "RUNNING"
        val completedSteps = if (completed) 3 else 1
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, account_business_connection_id, company_id, requested_by_account_id,
                 trigger_type, status, total_steps, completed_steps, started_at, completed_at,
                 created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, 3, ?, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            companyId,
            accountId,
            trigger,
            status,
            completedSteps,
            NOW.minusSeconds(1),
            NOW.takeIf { completed },
            NOW.minusSeconds(2),
            NOW,
        )
        insertTerminalStep(runId, naraStepId, "NARA_REGISTERED_INDUSTRIES", "SUCCESS")
        if (completed) {
            insertTerminalStep(runId, UUID.randomUUID(), "G2B_CAPABILITY_REPORT", "NO_DATA")
            insertTerminalStep(runId, UUID.randomUUID(), "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "NO_DATA")
        } else {
            insertPendingStep(runId, "G2B_CAPABILITY_REPORT")
            insertPendingStep(runId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
        }
        return RunFixture(runId, naraStepId)
    }

    private fun insertPendingAdminNaraRun(
        accountId: Long,
        companyId: Long,
    ): RunFixture {
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, company_id, requested_by_account_id, trigger_type, status,
                 total_steps, completed_steps, created_at, updated_at)
            VALUES (?, ?, ?, 'ADMIN_REFRESH', 'PENDING', 3, 0, ?, ?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', 'PENDING', 0, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            NOW,
            NOW,
            NOW,
        )
        return RunFixture(runId, stepId)
    }

    private fun insertTerminalStep(
        runId: UUID,
        stepId: UUID,
        type: String,
        status: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, last_attempt_started_at,
                 completed_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            type,
            status,
            NOW.minusSeconds(1),
            NOW,
            NOW.minusSeconds(2),
            NOW,
        )
    }

    private fun insertPendingStep(
        runId: UUID,
        type: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, ?, 'PENDING', 0, ?, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            type,
            NOW.minusSeconds(2),
            NOW.minusSeconds(2),
            NOW.minusSeconds(2),
        )
    }

    private fun insertReportPendingRemove(
        companyId: Long,
        snapshotId: UUID,
    ): UUID {
        val proposalId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_type, source_snapshot_id, status, version,
                 detected_at, created_at, updated_at)
            VALUES (?, ?, 'G2B_REPORT', ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            companyId,
            snapshotId,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposal_items
                (id, proposal_id, company_id, field_type, action, target_key,
                 certification_type, before_certification_status, expected_target_version,
                 before_value, status, created_at, updated_at)
            VALUES (?, ?, ?, 'PUBLIC_CERTIFICATION', 'REMOVE', ?, 'WOMEN_OWNED', 'YES', 1,
                    '{"status":"YES"}', 'PENDING', ?, ?)
            """.trimIndent(),
            itemId,
            proposalId,
            companyId,
            "a".repeat(64),
            NOW,
            NOW,
        )
        return itemId
    }

    private fun insertNaraPendingRemove(
        companyId: Long,
        run: RunFixture,
    ): UUID {
        val proposalId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_type, source_run_id, source_step_id,
                 status, version, detected_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', ?, ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            companyId,
            run.runId,
            run.naraStepId,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposal_items
                (id, proposal_id, company_id, field_type, action, target_key,
                 industry_item_type, industry_id, before_industry_present, after_industry_present,
                 expected_target_version, before_value, status, created_at, updated_at)
            VALUES (?, ?, ?, 'INDUSTRY', 'REMOVE', ?, 'MEMBERSHIP', ?, TRUE, FALSE,
                    1, '{"present":true}', 'PENDING', ?, ?)
            """.trimIndent(),
            itemId,
            proposalId,
            companyId,
            "b".repeat(64),
            industryId("4989"),
            NOW,
            NOW,
        )
        return itemId
    }

    private fun insertProcessedSnapshot(): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256,
                 status, total_row_count, success_row_count, company_count,
                 uploaded_at, processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', ?, ?, 'synthetic.tsv', ?, 'PROCESSED', 1, 1, 1,
                    ?, ?, ?, ?, ?)
            """.trimIndent(),
            id,
            "scope-${UUID.randomUUID()}",
            LocalDate.of(2026, 8, 14),
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
            NOW,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        return id
    }

    private fun itemStatus(itemId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_change_proposal_items WHERE id=?",
                String::class.java,
                itemId,
            ),
        )

    private fun insertCompany(): Long {
        val businessNumber = nextBusinessNumber()
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                    VALUES ('CONSTRUCTION', 'industry-scope', ?, 'representative', 'LEGACY') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    businessNumber,
                ),
            )
        insertLegacyBusinessIdentity(businessNumber, companyId)
        return companyId
    }

    private fun insertLegacyBusinessIdentity(
        businessNumber: String,
        companyId: Long,
    ) {
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,?,?)",
            businessNumber,
            companyId,
            NOW,
            NOW,
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "industry-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertConnection(accountId: Long): UUID {
        val businessNumber = nextBusinessNumber()
        jdbc.update(
            """
            INSERT INTO business_identities(business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            """.trimIndent(),
            businessNumber,
            NOW,
            NOW,
        )
        val connectionId = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            accountId,
            businessNumber,
            NOW,
            NOW,
            NOW,
        )
        return connectionId
    }

    private fun industryId(code: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun nextBusinessNumber(): String =
        UUID
            .randomUUID()
            .mostSignificantBits
            .toULong()
            .toString()
            .takeLast(10)
            .padStart(10, '0')

    private data class RunFixture(
        val runId: UUID,
        val naraStepId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")
    }
}
