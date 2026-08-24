package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionOutcome
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionService
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.PermissiveCompanyAuthorizationTestConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, PermissiveCompanyAuthorizationTestConfiguration::class)
class CompanyProfileReportProjectionPersistenceTest {
    @Autowired
    private lateinit var ingestUseCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var projectionUseCase: ProjectCompanyProfileFromReportUseCase

    @Autowired
    private lateinit var proposalDecision: CompanyProfileProposalDecisionTransactionService

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `exact business company의 빈 effective만 initial history provenance로 저장하고 company와 industry를 변경하지 않는다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber, "확정 회사명")
        val industryId = industryId("4989")
        jdbc.update(
            "INSERT INTO company_industries(company_id, industry_id, is_primary) VALUES (?, ?, TRUE)",
            companyId,
            industryId,
        )
        val snapshotId =
            ingest(
                businessNumber,
                LocalDate.of(2026, 1, 1),
                listOf(row("보고서 다른 회사명", businessNumber, "토공사업", "0", "Y", "Y", "N", "")),
            )

        val result = projectionUseCase.project(ProjectCompanyProfileFromReportCommand(snapshotId, companyId))

        assertThat(result.outcome).isEqualTo(CompanyProfileReportProjectionOutcome.PROJECTED)
        assertThat(result.initialValueCount).isEqualTo(4)
        assertThat(result.proposalItemCount).isZero()
        assertThat(singleValue("SELECT amount_krw FROM company_construction_capability_entries WHERE company_id=?", companyId).toString())
            .isEqualTo("0")
        assertThat(singleValue("SELECT assessment_year FROM company_construction_capability_entries WHERE company_id=?", companyId))
            .isNull()
        assertThat(count("company_construction_capability_entry_history", "company_id", companyId)).isEqualTo(1)
        assertThat(count("company_construction_capability_provenances", "capability_entry_id", capabilityId(companyId))).isEqualTo(1)
        assertThat(count("company_public_certification_values", "company_id", companyId)).isEqualTo(3)
        assertThat(count("company_public_certification_value_history", "company_id", companyId)).isEqualTo(3)
        assertThat(count("company_public_certification_provenances", "source_snapshot_id", snapshotId)).isEqualTo(3)
        assertThat(jdbc.queryForObject("SELECT company_name FROM companies WHERE id=?", String::class.java, companyId))
            .isEqualTo("확정 회사명")
        assertThat(
            jdbc.queryForMap(
                "SELECT count(*) AS row_count, min(value_source) AS source FROM company_industries WHERE company_id=? AND deleted_at IS NULL",
                companyId,
            ),
        ).containsEntry("row_count", 1L).containsEntry("source", "USER_CONFIRMED")

        val entryId = capabilityId(companyId)
        val removedAt =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT confirmed_at FROM company_construction_capability_entries WHERE id=?",
                    OffsetDateTime::class.java,
                    entryId,
                ),
            ).plusSeconds(1)
        val removerAccountId = insertAccount()
        jdbc.update(
            "UPDATE company_construction_capability_entry_history SET valid_to=? WHERE capability_entry_id=? AND valid_to IS NULL",
            removedAt,
            entryId,
        )
        jdbc.update(
            """
            UPDATE company_construction_capability_entries
            SET is_active=FALSE, version=2, value_source='ADMIN_MANUAL', source_snapshot_id=NULL,
                source_observation_id=NULL, source_snapshot_date=NULL, confirmed_by_account_id=?,
                deactivated_at=?, updated_at=? WHERE id=?
            """.trimIndent(),
            removerAccountId,
            removedAt,
            removedAt,
            entryId,
        )
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entry_history
                (capability_entry_id, company_id, display_industry_id, normalized_source_name, action,
                 before_amount_krw, before_representative_license, resulting_version, value_source,
                 confirmed_by_account_id, valid_from, created_at)
            VALUES (?, ?, ?, '토공사업', 'REMOVE', 0, TRUE, 2, 'ADMIN_MANUAL', ?, ?, ?)
            """.trimIndent(),
            entryId,
            companyId,
            industryId,
            removerAccountId,
            removedAt,
            removedAt,
        )
        assertThat(count("company_construction_capability_entries", "id", entryId)).isEqualTo(1)
        assertThat(count("company_construction_capability_provenances", "capability_entry_id", entryId)).isEqualTo(1)

        val reactivationSnapshot =
            ingest(
                businessNumber,
                LocalDate.of(2026, 1, 2),
                listOf(row("회사", businessNumber, "토공사업", "0", "Y", "Y", "N", "")),
            )
        val reactivation =
            projectionUseCase.project(ProjectCompanyProfileFromReportCommand(reactivationSnapshot, companyId))
        assertThat(reactivation.initialValueCount).isZero()
        assertThat(reactivation.proposalItemCount).isEqualTo(1)
        assertThat(
            jdbc.queryForMap(
                """
                SELECT action, expected_target_version
                FROM company_profile_change_proposal_items
                WHERE company_id=? AND field_type='CAPABILITY_AMOUNT' AND status='PENDING'
                """.trimIndent(),
                companyId,
            ),
        ).containsEntry("action", "ADD").containsEntry("expected_target_version", 2L)
    }

    @Test
    fun `새 full snapshot은 pending을 supersede하고 계속된 diff만 최신 pending으로 재생성한다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val initialSnapshot =
            ingest(
                businessNumber,
                LocalDate.of(2026, 2, 1),
                listOf(
                    row("회사", businessNumber, "토공사업", "100", "Y", "Y", "N", "N"),
                    row("회사", businessNumber, "포장공사업", "200", "N", "Y", "N", "N"),
                ),
            )
        projectionUseCase.project(ProjectCompanyProfileFromReportCommand(initialSnapshot, companyId))

        val changedSnapshot =
            ingest(
                businessNumber,
                LocalDate.of(2026, 2, 2),
                listOf(
                    row("무시할 이름", businessNumber, "토공사업", "150", "N", "N", "N", "N"),
                    row("무시할 이름", businessNumber, "도장공사업", "300", "Y", "N", "N", "N"),
                ),
            )
        val changed = projectionUseCase.project(ProjectCompanyProfileFromReportCommand(changedSnapshot, companyId))
        assertThat(changed.proposalItemCount).isEqualTo(4)
        val firstProposal = proposalId(companyId, changedSnapshot)
        val accountId = insertAccount()
        jdbc.update(
            """
            UPDATE company_profile_change_proposal_items
            SET status='ACCEPTED', decided_by_account_id=?,
                decided_at=GREATEST(clock_timestamp(), created_at),
                updated_at=GREATEST(clock_timestamp(), created_at)
            WHERE id=(SELECT id FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY id LIMIT 1)
            """.trimIndent(),
            accountId,
            firstProposal,
        )

        val continuedSnapshot =
            ingest(
                businessNumber,
                LocalDate.of(2026, 2, 3),
                listOf(
                    row("회사", businessNumber, "토공사업", "150", "N", "N", "N", "N"),
                    row("회사", businessNumber, "도장공사업", "300", "Y", "N", "N", "N"),
                ),
            )
        projectionUseCase.project(ProjectCompanyProfileFromReportCommand(continuedSnapshot, companyId))

        assertThat(jdbc.queryForObject("SELECT status FROM company_profile_change_proposals WHERE id=?", String::class.java, firstProposal))
            .isEqualTo("DECIDED")
        assertThat(statusCounts(firstProposal)).containsEntry("ACCEPTED", 1L).containsEntry("SUPERSEDED", 3L)
        val latestProposal = proposalId(companyId, continuedSnapshot)
        assertThat(statusCounts(latestProposal)).containsEntry("PENDING", 4L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_change_proposal_items WHERE company_id=? AND status='PENDING'",
                Long::class.java,
                companyId,
            ),
        ).isEqualTo(4)

        val equalSnapshot =
            ingest(
                businessNumber,
                LocalDate.of(2026, 2, 4),
                listOf(
                    row("회사", businessNumber, "토공사업", "100", "Y", "Y", "N", "N"),
                    row("회사", businessNumber, "포장공사업", "200", "N", "Y", "N", "N"),
                ),
            )
        val equal = projectionUseCase.project(ProjectCompanyProfileFromReportCommand(equalSnapshot, companyId))

        assertThat(equal.proposalItemCount).isZero()
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_profile_change_proposals WHERE id=?", String::class.java, latestProposal),
        ).isEqualTo("SUPERSEDED")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_profile_change_proposals WHERE company_id=? AND source_snapshot_id=?",
                Long::class.java,
                companyId,
                equalSnapshot,
            ),
        ).isZero()
    }

    @Test
    fun `manual assessment year는 같은 report 값의 provenance를 추가해도 변경하지 않는다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val snapshotId =
            ingest(
                businessNumber,
                LocalDate.of(2026, 3, 1),
                listOf(row("회사", businessNumber, "토공사업", "100", "Y", "N", "N", "N")),
            )
        insertManualCapability(companyId)

        val result = projectionUseCase.project(ProjectCompanyProfileFromReportCommand(snapshotId, companyId))

        assertThat(result.provenanceCount).isEqualTo(1)
        assertThat(
            jdbc.queryForMap(
                "SELECT amount_krw, assessment_year, value_source, version FROM company_construction_capability_entries WHERE company_id=?",
                companyId,
            ),
        ).containsEntry("amount_krw", java.math.BigDecimal("100"))
            .containsEntry("assessment_year", 2024)
            .containsEntry("value_source", "ADMIN_MANUAL")
            .containsEntry("version", 1L)
    }

    @Test
    fun `blank amount와 unmapped 업종은 observation에만 남고 capability initial proposal에서 제외한다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val snapshotId =
            ingest(
                businessNumber,
                LocalDate.of(2026, 3, 2),
                listOf(
                    row("회사", businessNumber, "토공사업", "", "Y", "N", "N", "N"),
                    row("회사", businessNumber, "시설물유지관리업", "100", "N", "N", "N", "N"),
                ),
            )

        val result = projectionUseCase.project(ProjectCompanyProfileFromReportCommand(snapshotId, companyId))

        assertThat(result.initialValueCount).isEqualTo(3)
        assertThat(result.proposalItemCount).isZero()
        assertThat(count("company_construction_capability_entries", "company_id", companyId)).isZero()
        assertThat(
            jdbc.queryForList(
                """
                SELECT mapping_status FROM procurement_company_capability_observations observation
                JOIN procurement_company_report_companies report_company ON report_company.id=observation.report_company_id
                WHERE report_company.snapshot_id=? ORDER BY observation.id
                """.trimIndent(),
                String::class.java,
                snapshotId,
            ),
        ).containsExactly("OFFICIAL_SUCCESSOR", "UNMAPPED")
    }

    @Test
    fun `full snapshot에서 회사가 사라지면 profile은 유지하고 capability certification REMOVE proposal을 만든다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber, "보존 회사")
        val initialSnapshot =
            ingest(
                businessNumber,
                LocalDate.of(2026, 3, 3),
                listOf(row("보고서 회사", businessNumber, "토공사업", "100", "Y", "Y", "N", "N")),
            )
        projectionUseCase.project(ProjectCompanyProfileFromReportCommand(initialSnapshot, companyId))

        val otherBusinessNumber = nextBusinessNumber()
        val missingSnapshot =
            ingest(
                otherBusinessNumber,
                LocalDate.of(2026, 3, 4),
                listOf(row("다른 회사", otherBusinessNumber, "토공사업", "200", "N", "N", "N", "N")),
            )
        val result = projectionUseCase.project(ProjectCompanyProfileFromReportCommand(missingSnapshot, companyId))

        assertThat(result.proposalItemCount).isEqualTo(4)
        val proposalId = proposalId(companyId, missingSnapshot)
        assertThat(
            jdbc.queryForList(
                "SELECT action FROM company_profile_change_proposal_items WHERE company_id=? ORDER BY field_type, id",
                String::class.java,
                companyId,
            ),
        ).containsOnly("REMOVE")

        val provenanceBefore =
            count("company_construction_capability_provenances", "capability_entry_id", capabilityId(companyId)) +
                count("company_public_certification_provenances", "source_snapshot_id", initialSnapshot)
        val decisions =
            jdbc.query(
                "SELECT id,version FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY id",
                { rs, _ ->
                    CompanyProfileProposalItemDecisionCommand(
                        UUID.fromString(rs.getString("id")),
                        CompanyProfileProposalDecision.ACCEPT,
                        rs.getLong("version"),
                    )
                },
                proposalId,
            )

        val outcome = proposalDecision.decide(insertAccount(), companyId, proposalId, decisions)

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(
            jdbc.queryForMap(
                "SELECT is_active,version,value_source,source_snapshot_id,source_observation_id,source_snapshot_date " +
                    "FROM company_construction_capability_entries WHERE company_id=?",
                companyId,
            ),
        ).containsEntry("is_active", false)
            .containsEntry("version", 2L)
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("source_snapshot_id", missingSnapshot)
            .containsEntry("source_observation_id", null)
            .containsEntry("source_snapshot_date", java.sql.Date.valueOf(LocalDate.of(2026, 3, 4)))
        assertThat(
            jdbc.queryForList(
                "SELECT certification_type,is_active,version,value_source,source_snapshot_id,source_observation_id," +
                    "source_snapshot_date " +
                    "FROM company_public_certification_values WHERE company_id=? ORDER BY certification_type",
                companyId,
            ),
        ).allSatisfy { current ->
            assertThat(current)
                .containsEntry("is_active", false)
                .containsEntry("version", 2L)
                .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
                .containsEntry("source_snapshot_id", missingSnapshot)
                .containsEntry("source_observation_id", null)
                .containsEntry("source_snapshot_date", java.sql.Date.valueOf(LocalDate.of(2026, 3, 4)))
        }.hasSize(3)
        assertThat(
            jdbc.queryForList(
                "SELECT action,resulting_version,valid_to,source_snapshot_id,source_observation_id " +
                    "FROM company_construction_capability_entry_history WHERE company_id=? ORDER BY resulting_version",
                companyId,
            ),
        ).satisfiesExactly(
            { history -> assertThat(history).containsEntry("action", "ADD").matches { it["valid_to"] != null } },
            { history ->
                assertThat(history)
                    .containsEntry("action", "REMOVE")
                    .containsEntry("resulting_version", 2L)
                    .containsEntry("valid_to", null)
                    .containsEntry("source_snapshot_id", missingSnapshot)
                    .containsEntry("source_observation_id", null)
            },
        )
        val certificationHistory =
            jdbc.queryForList(
                "SELECT action,resulting_version,valid_to,source_snapshot_id,source_observation_id " +
                    "FROM company_public_certification_value_history WHERE company_id=? ORDER BY certification_type,resulting_version",
                companyId,
            )
        assertThat(certificationHistory).hasSize(6)
        assertThat(certificationHistory.filter { it["action"] == "ADD" })
            .allSatisfy { history -> assertThat(history["valid_to"]).isNotNull() }
            .hasSize(3)
        assertThat(certificationHistory.filter { it["action"] == "REMOVE" })
            .allSatisfy { history ->
                assertThat(history)
                    .containsEntry("resulting_version", 2L)
                    .containsEntry("valid_to", null)
                    .containsEntry("source_snapshot_id", missingSnapshot)
                    .containsEntry("source_observation_id", null)
            }.hasSize(3)
        assertThat(
            count("company_construction_capability_provenances", "capability_entry_id", capabilityId(companyId)) +
                count("company_public_certification_provenances", "source_snapshot_id", initialSnapshot),
        ).isEqualTo(provenanceBefore)
        assertThat(count("company_public_certification_provenances", "source_snapshot_id", missingSnapshot)).isZero()
        assertThat(count("company_construction_capability_provenances", "source_snapshot_id", missingSnapshot)).isZero()
        assertThat(statusCounts(proposalId)).containsExactlyEntriesOf(mapOf("ACCEPTED" to 4L))
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_profile_change_proposals WHERE id=?", String::class.java, proposalId),
        ).isEqualTo("DECIDED")
        assertThat(jdbc.queryForObject("SELECT company_name FROM companies WHERE id=?", String::class.java, companyId))
            .isEqualTo("보존 회사")
    }

    @Test
    fun `같은 snapshot 동시 projection은 하나만 반영하고 다른 요청은 replay한다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val snapshotId =
            ingest(
                businessNumber,
                LocalDate.of(2026, 4, 1),
                listOf(row("회사", businessNumber, "토공사업", "100", "Y", "N", "N", "N")),
            )
        val executor = Executors.newFixedThreadPool(2)
        try {
            val task =
                Callable {
                    projectionUseCase.project(ProjectCompanyProfileFromReportCommand(snapshotId, companyId))
                }
            val results =
                listOf(
                    executor.submit(task),
                    executor.submit(task),
                ).map { it.get() }

            assertThat(results.map { it.outcome })
                .containsExactlyInAnyOrder(CompanyProfileReportProjectionOutcome.PROJECTED, CompanyProfileReportProjectionOutcome.REPLAYED)
            assertThat(count("company_construction_capability_entries", "company_id", companyId)).isEqualTo(1)
            assertThat(count("company_profile_report_projection_states", "company_id", companyId)).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `partial snapshot은 projection source가 아니며 stale과 replay는 write하지 않는다`() {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val partialText =
            "$HEADER\n" +
                row("회사", businessNumber, "토공사업", "100", "Y", "N", "N", "N") + "\n" +
                "실패회사\tINVALID\t일반\t토공사업\tN\tN\tN\tN\t100\n"
        val partial = ingestText(LocalDate.of(2026, 5, 1), partialText)

        val exception =
            assertThrows<MateException> {
                projectionUseCase.project(ProjectCompanyProfileFromReportCommand(partial, companyId))
            }
        assertThat(exception.errorCode).isEqualTo(CompanyProfileProjectionErrorCode.SNAPSHOT_NOT_AUTHORITATIVE)

        val older =
            ingest(
                businessNumber,
                LocalDate.of(2026, 5, 2),
                listOf(row("회사", businessNumber, "토공사업", "100", "Y", "N", "N", "N")),
            )
        val newer =
            ingest(
                businessNumber,
                LocalDate.of(2026, 5, 3),
                listOf(row("회사", businessNumber, "토공사업", "100", "Y", "N", "N", "N")),
            )
        assertThat(projectionUseCase.project(ProjectCompanyProfileFromReportCommand(newer, companyId)).outcome)
            .isEqualTo(CompanyProfileReportProjectionOutcome.PROJECTED)
        assertThat(projectionUseCase.project(ProjectCompanyProfileFromReportCommand(newer, companyId)).outcome)
            .isEqualTo(CompanyProfileReportProjectionOutcome.REPLAYED)
        assertThat(projectionUseCase.project(ProjectCompanyProfileFromReportCommand(older, companyId)).outcome)
            .isEqualTo(CompanyProfileReportProjectionOutcome.STALE)
    }

    private fun ingest(
        businessNumber: String,
        snapshotDate: LocalDate,
        rows: List<String>,
    ): UUID = ingestText(snapshotDate, "$HEADER\n${rows.joinToString("\n")}\n")

    private fun ingestText(
        snapshotDate: LocalDate,
        text: String,
    ): UUID =
        ingestUseCase
            .ingest(
                IngestProcurementCompanyReportCommand(
                    idempotencyKey = UUID.randomUUID(),
                    reportName = "projection-${UUID.randomUUID()}",
                    snapshotDate = snapshotDate,
                    uploadSource = SyntheticProcurementCompanyReportFixture.source(text),
                ),
            ).snapshotId

    @Suppress("LongParameterList")
    private fun row(
        companyName: String,
        businessNumber: String,
        industryName: String,
        amount: String,
        representative: String,
        women: String,
        disabled: String,
        social: String,
    ): String = "$companyName\t$businessNumber\t일반\t$industryName\t$representative\t$women\t$disabled\t$social\t$amount"

    private fun insertCompany(
        businessNumber: String,
        name: String = "회사",
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', ?, ?, '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                name,
                businessNumber,
            ),
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "projection-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertManualCapability(companyId: Long) {
        val entryId = UUID.randomUUID()
        val confirmerId = insertAccount()
        val now = OffsetDateTime.parse("2026-01-01T00:00:00Z")
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entries
                (id, company_id, display_industry_id, normalized_source_name, assessment_subject_name,
                 amount_krw, assessment_year, representative_license, value_source, version, is_active,
                 confirmed_by_account_id, confirmed_at, created_at, updated_at)
            VALUES (?, ?, ?, '토공사업', '토공사', 100, 2024, TRUE, 'ADMIN_MANUAL', 1, TRUE, ?, ?, ?, ?)
            """.trimIndent(),
            entryId,
            companyId,
            industryId("4989"),
            confirmerId,
            now,
            now,
            now,
        )
        jdbc.update(
            """
            INSERT INTO company_construction_capability_entry_history
                (capability_entry_id, company_id, display_industry_id, normalized_source_name, action,
                 after_amount_krw, after_representative_license, after_assessment_year, resulting_version,
                 value_source, confirmed_by_account_id, valid_from, created_at)
            VALUES (?, ?, ?, '토공사업', 'ADD', 100, TRUE, 2024, 1, 'ADMIN_MANUAL', ?, ?, ?)
            """.trimIndent(),
            entryId,
            companyId,
            industryId("4989"),
            confirmerId,
            now,
            now,
        )
    }

    private fun proposalId(
        companyId: Long,
        snapshotId: UUID,
    ): UUID =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM company_profile_change_proposals WHERE company_id=? AND source_snapshot_id=?",
                UUID::class.java,
                companyId,
                snapshotId,
            ),
        )

    private fun statusCounts(proposalId: UUID): Map<String, Long> =
        jdbc
            .queryForList(
                "SELECT status, count(*) AS count FROM company_profile_change_proposal_items WHERE proposal_id=? GROUP BY status",
                proposalId,
            ).associate { it["status"].toString() to (it["count"] as Number).toLong() }

    private fun capabilityId(companyId: Long): UUID =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM company_construction_capability_entries WHERE company_id=?",
                UUID::class.java,
                companyId,
            ),
        )

    private fun industryId(code: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun count(
        table: String,
        column: String,
        value: Any,
    ): Long = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE $column=?", Long::class.java, value))

    private fun singleValue(
        sql: String,
        value: Any,
    ): Any? = jdbc.queryForMap(sql, value).values.single()

    private fun nextBusinessNumber(): String {
        val prefix = (businessSequence++ % 1_000_000_000).toString().padStart(9, '0')
        val weights = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)
        var sum = prefix.indices.sumOf { (prefix[it] - '0') * weights[it] }
        sum += ((prefix[8] - '0') * 5) / 10
        return prefix + ((10 - sum % 10) % 10)
    }

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
        var businessSequence = 700_000_000
    }
}
