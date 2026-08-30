package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** V99가 과거 자료를 유지하면서 현재 회사에 자동 반영된 값만 해제할 수 있게 하는지 검증한다. */
@Testcontainers
class CompanyBusinessNumberCorrectionStateResetMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private var accountId: Long = 0
    private var companyId: Long = 0
    private var signupConnectionId: UUID = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
        val server = SharedPostgresTestServers.migration
        server.resetMigrationDatabase(98)
        val postgres = server.container
        jdbc = JdbcTemplate(DriverManagerDataSource(postgres.jdbcUrl, postgres.username, postgres.password))
        accountId = insertAccount()
        companyId = insertCompany(COMPANY_NUMBER, "번호 정정 회사")
        signupConnectionId = insertConnection(SIGNUP_NUMBER)
        insertRun(ADMIN_RUN_ID, "ADMIN_REFRESH", companyId = companyId)
        insertRun(SIGNUP_RUN_ID, "SIGNUP", connectionId = signupConnectionId)
        migrateToV99()
    }

    @Test
    fun `V99는 자동 업종을 과거 행에 남기고 새 행과 ADD 이력으로 다시 활성화할 수 있다`() {
        val source = insertNaraSource()
        val oldMembershipId = insertAutomaticIndustry(source, deletedAt = null)
        insertIndustryHistory(oldMembershipId, source, "ADD", version = 1, beforeActive = false, afterActive = true)

        jdbc.update(
            "UPDATE company_industry_history SET valid_to=? WHERE company_industry_id=? AND valid_to IS NULL",
            LATER,
            oldMembershipId,
        )
        jdbc.update(
            "UPDATE company_industries SET is_primary=FALSE,deleted_at=?,version=2,updated_at=? WHERE id=?",
            LATER,
            LATER,
            oldMembershipId,
        )
        insertIndustryHistory(oldMembershipId, source, "REMOVE", version = 2, beforeActive = true, afterActive = false)

        val replacementSource = insertNaraObservation(source.runId, source.stepId, order = 2, industryId = source.industryId)
        val replacementId = insertAutomaticIndustry(replacementSource, deletedAt = null)
        insertIndustryHistory(replacementId, replacementSource, "ADD", version = 1, beforeActive = false, afterActive = true)

        assertThat(jdbc.queryForObject("SELECT deleted_at FROM company_industries WHERE id=?", OffsetDateTime::class.java, oldMembershipId))
            .isEqualTo(LATER)
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM company_industries WHERE id=?", OffsetDateTime::class.java, replacementId))
            .isNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_history WHERE company_industry_id=? AND action='REMOVE' AND source_observation_id=?",
                Long::class.java,
                oldMembershipId,
                source.observationId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `V99는 자동 대표 업종의 공개자료 근거와 이력을 보존하고 현재 선택만 해제한다`() {
        val source = insertNaraSource()
        val membershipId = insertAutomaticIndustry(source, deletedAt = null)
        jdbc.update(
            """
            INSERT INTO company_industry_representative_states
                (company_id,representative_status,selected_company_industry_id,version,value_source,
                 source_run_id,source_step_id,source_observation_id,confirmed_at,created_at,updated_at)
            VALUES (?,'SELECTED',?,1,'AUTO_INITIAL',?,?,?,?,?,?)
            """.trimIndent(),
            companyId,
            membershipId,
            source.runId,
            source.stepId,
            source.observationId,
            NOW,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_industry_representative_history
                (company_id,action,after_status,after_selected_company_industry_id,resulting_version,value_source,
                 source_run_id,source_step_id,source_observation_id,valid_from,created_at)
            VALUES (?,'INITIAL','SELECTED',?,1,'AUTO_INITIAL',?,?,?,?,?)
            """.trimIndent(),
            companyId,
            membershipId,
            source.runId,
            source.stepId,
            source.observationId,
            NOW,
            NOW,
        )
        jdbc.update(
            """
            INSERT INTO company_industry_representative_provenances
                (company_id,source_run_id,source_step_id,selected_source_observation_id,observed_at,created_at)
            VALUES (?,?,?,?,?,?)
            """.trimIndent(),
            companyId,
            source.runId,
            source.stepId,
            source.observationId,
            NOW,
            NOW,
        )

        jdbc.update(
            "UPDATE company_industry_representative_history SET valid_to=? WHERE company_id=? AND valid_to IS NULL",
            LATER,
            companyId,
        )
        jdbc.update(
            """
            UPDATE company_industry_representative_states
            SET representative_status='UNDETERMINED',selected_company_industry_id=NULL,version=2,updated_at=?
            WHERE company_id=?
            """.trimIndent(),
            LATER,
            companyId,
        )
        jdbc.update(
            """
            INSERT INTO company_industry_representative_history
                (company_id,action,before_status,after_status,before_selected_company_industry_id,
                 after_selected_company_industry_id,resulting_version,value_source,source_run_id,source_step_id,
                 source_observation_id,valid_from,created_at)
            VALUES (?,'UPDATE','SELECTED','UNDETERMINED',?,NULL,2,'AUTO_INITIAL',?,?,?,?,?)
            """.trimIndent(),
            companyId,
            membershipId,
            source.runId,
            source.stepId,
            source.observationId,
            LATER,
            LATER,
        )

        val current = jdbc.queryForMap("SELECT * FROM company_industry_representative_states WHERE company_id=?", companyId)
        assertThat(current["representative_status"]).isEqualTo("UNDETERMINED")
        assertThat(current["selected_company_industry_id"]).isNull()
        assertThat(current["version"]).isEqualTo(2L)
        assertThat(current["source_run_id"]).isEqualTo(source.runId)
        assertThat(current["source_step_id"]).isEqualTo(source.stepId)
        assertThat(current["source_observation_id"]).isEqualTo(source.observationId)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_representative_history WHERE company_id=? AND value_source='AUTO_INITIAL'",
                Long::class.java,
                companyId,
            ),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_representative_provenances WHERE company_id=? AND selected_source_observation_id=?",
                Long::class.java,
                companyId,
                source.observationId,
            ),
        ).isEqualTo(1)

        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_industry_representative_states SET value_source='AUTO_INITIAL',source_run_id=NULL WHERE company_id=?",
                companyId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_industry_representative_states SET value_source='USER_CONFIRMED',confirmed_by_account_id=? WHERE company_id=?",
                accountId,
                companyId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_industry_representative_states SET value_source='ADMIN_ACCEPTED_EXTERNAL',confirmed_by_account_id=? WHERE company_id=?",
                accountId,
                companyId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                INSERT INTO company_industry_representative_history
                    (company_id,action,before_status,after_status,resulting_version,value_source,
                     source_run_id,source_step_id,source_observation_id,confirmed_by_account_id,valid_from,created_at)
                VALUES (?,'UPDATE','UNDETERMINED','UNDETERMINED',3,'USER_CONFIRMED',?,?,?,?,?,?)
                """.trimIndent(),
                companyId,
                source.runId,
                source.stepId,
                source.observationId,
                accountId,
                LATER.plusSeconds(1),
                LATER.plusSeconds(1),
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                """
                INSERT INTO company_industry_representative_history
                    (company_id,action,before_status,after_status,resulting_version,value_source,
                     source_run_id,source_step_id,source_observation_id,confirmed_by_account_id,valid_from,created_at)
                VALUES (?,'UPDATE','UNDETERMINED','UNDETERMINED',3,'ADMIN_ACCEPTED_EXTERNAL',?,?,?,?,?,?)
                """.trimIndent(),
                companyId,
                source.runId,
                source.stepId,
                source.observationId,
                accountId,
                LATER.plusSeconds(1),
                LATER.plusSeconds(1),
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `V99는 자동 역량과 인증을 비활성화하고 같은 행을 새 근거로 다시 활성화할 수 있다`() {
        val oldSource = insertReportSource(snapshotDate = SNAPSHOT_DATE.minusDays(1), amount = 100, certificationStatus = "YES")
        val capabilityId = insertAutomaticCapability(oldSource)
        val certificationId = insertAutomaticCertification(oldSource)
        insertCapabilityHistory(capabilityId, oldSource, "ADD", 1, beforeAmount = null, afterAmount = 100)
        insertCertificationHistory(certificationId, oldSource, "ADD", 1, beforeStatus = null, afterStatus = "YES")

        closeCapabilityHistory(capabilityId)
        closeCertificationHistory(certificationId)
        jdbc.update(
            "UPDATE company_construction_capability_entries SET is_active=FALSE,deactivated_at=?,version=2,updated_at=? WHERE id=?",
            LATER,
            LATER,
            capabilityId,
        )
        jdbc.update(
            "UPDATE company_public_certification_values SET is_active=FALSE,deactivated_at=?,version=2,updated_at=? WHERE id=?",
            LATER,
            LATER,
            certificationId,
        )
        insertCapabilityHistory(capabilityId, oldSource, "REMOVE", 2, beforeAmount = 100, afterAmount = null)
        insertCertificationHistory(certificationId, oldSource, "REMOVE", 2, beforeStatus = "YES", afterStatus = null)

        val targetSource =
            insertReportSource(
                industryId = oldSource.industryId,
                snapshotDate = SNAPSHOT_DATE,
                amount = 200,
                certificationStatus = "NO",
            )
        closeCapabilityHistory(capabilityId)
        closeCertificationHistory(certificationId)
        jdbc.update(
            "UPDATE company_construction_capability_entries SET amount_krw=200,source_snapshot_id=?,source_observation_id=?,source_snapshot_date=?,is_active=TRUE,deactivated_at=NULL,version=3,updated_at=? WHERE id=?",
            targetSource.snapshotId,
            targetSource.capabilityObservationId,
            targetSource.snapshotDate,
            LATER.plusSeconds(1),
            capabilityId,
        )
        jdbc.update(
            "UPDATE company_public_certification_values SET certification_status='NO',source_snapshot_id=?,source_observation_id=?,source_snapshot_date=?,is_active=TRUE,deactivated_at=NULL,version=3,updated_at=? WHERE id=?",
            targetSource.snapshotId,
            targetSource.certificationObservationId,
            targetSource.snapshotDate,
            LATER.plusSeconds(1),
            certificationId,
        )
        insertCapabilityHistory(capabilityId, targetSource, "UPDATE", 3, beforeAmount = 100, afterAmount = 200)
        insertCertificationHistory(certificationId, targetSource, "UPDATE", 3, beforeStatus = "YES", afterStatus = "NO")

        assertThat(
            jdbc.queryForObject(
                "SELECT is_active FROM company_construction_capability_entries WHERE id=?",
                Boolean::class.java,
                capabilityId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT is_active FROM company_public_certification_values WHERE id=?",
                Boolean::class.java,
                certificationId,
            ),
        ).isTrue()
        assertThat(
            jdbc.queryForObject(
                "SELECT source_snapshot_id FROM company_construction_capability_entries WHERE id=?",
                UUID::class.java,
                capabilityId,
            ),
        ).isEqualTo(targetSource.snapshotId)
        assertThat(
            jdbc.queryForObject(
                "SELECT source_snapshot_id FROM company_public_certification_values WHERE id=?",
                UUID::class.java,
                certificationId,
            ),
        ).isEqualTo(targetSource.snapshotId)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history WHERE capability_entry_id=? AND resulting_version IN (1,2) AND source_snapshot_id=?",
                Long::class.java,
                capabilityId,
                oldSource.snapshotId,
            ),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history WHERE capability_entry_id=? AND resulting_version=3 AND source_snapshot_id=? AND source_observation_id=?",
                Long::class.java,
                capabilityId,
                targetSource.snapshotId,
                targetSource.capabilityObservationId,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_value_history WHERE certification_value_id=? AND resulting_version IN (1,2) AND source_snapshot_id=?",
                Long::class.java,
                certificationId,
                oldSource.snapshotId,
            ),
        ).isEqualTo(2)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_value_history WHERE certification_value_id=? AND resulting_version=3 AND source_snapshot_id=? AND source_observation_id=?",
                Long::class.java,
                certificationId,
                targetSource.snapshotId,
                targetSource.certificationObservationId,
            ),
        ).isEqualTo(1)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_construction_capability_entries SET value_source='AUTO_INITIAL',source_observation_id=NULL WHERE id=?",
                capabilityId,
            )
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `V99는 공사실적의 회사 연결을 유지하고 현재 조회 제외 시각만 한 번 기록한다`() {
        val stepId = insertStep(ADMIN_RUN_ID, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
        val observationId = insertPerformanceObservation(stepId, companyId)

        assertThat(jdbc.update("UPDATE company_procurement_performance_observations SET detached_at=? WHERE id=?", LATER, observationId))
            .isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isEqualTo(companyId)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_procurement_performance_observations SET detached_at=? WHERE id=?",
                LATER.plusSeconds(1),
                observationId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update("UPDATE company_procurement_performance_observations SET company_id=NULL WHERE id=?", observationId)
        }.isInstanceOf(DataAccessException::class.java)

        val unownedId = insertPerformanceObservation(stepId, null, periodEnd = LocalDate.of(2026, 7, 31))
        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_procurement_performance_observations SET company_id=?,detached_at=? WHERE id=?",
                companyId,
                LATER,
                unownedId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE indexname='idx_company_procurement_performance_observation_company_period'",
                String::class.java,
            ),
        ).contains("detached_at IS NULL")
    }

    @Test
    fun `V99는 공개정보 조회를 시작한 사업자번호를 채우고 이후 변경을 막는다`() {
        assertThat(
            jdbc
                .queryForObject(
                    "SELECT business_number FROM company_profile_enrichment_runs WHERE id=?",
                    String::class.java,
                    ADMIN_RUN_ID,
                )?.trim(),
        ).isEqualTo(COMPANY_NUMBER)
        assertThat(
            jdbc
                .queryForObject(
                    "SELECT business_number FROM company_profile_enrichment_runs WHERE id=?",
                    String::class.java,
                    SIGNUP_RUN_ID,
                )?.trim(),
        ).isEqualTo(SIGNUP_NUMBER)

        val nextConnection = insertConnection(NEXT_SIGNUP_NUMBER, insertAccount())
        val nextRunId = UUID.randomUUID()
        insertRun(nextRunId, "SIGNUP", connectionId = nextConnection)
        assertThat(
            jdbc
                .queryForObject(
                    "SELECT business_number FROM company_profile_enrichment_runs WHERE id=?",
                    String::class.java,
                    nextRunId,
                )?.trim(),
        ).isEqualTo(NEXT_SIGNUP_NUMBER)
        assertThatThrownBy {
            jdbc.update("UPDATE company_profile_enrichment_runs SET business_number=? WHERE id=?", SIGNUP_NUMBER, nextRunId)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            insertRun(UUID.randomUUID(), "SIGNUP", connectionId = nextConnection, businessNumber = COMPANY_NUMBER)
        }.isInstanceOf(DataAccessException::class.java)
    }

    @Test
    fun `V99는 새 자료가 없는 제안을 무효화하고 완료 상태 혼합을 결정 완료로 저장한다`() {
        val invalidatedSource = insertNaraSource()
        val invalidatedProposalId = insertIndustryProposal(invalidatedSource, companyId)
        val invalidatedItemId = insertIndustryProposalItem(invalidatedProposalId, invalidatedSource, companyId, "PENDING", "a")
        val invalidShapeItemId = insertIndustryProposalItem(invalidatedProposalId, invalidatedSource, companyId, "PENDING", "b")

        assertThatThrownBy {
            jdbc.update(
                "UPDATE company_profile_change_proposal_items SET status='INVALIDATED',updated_at=? WHERE id=?",
                LATER,
                invalidShapeItemId,
            )
        }.isInstanceOf(DataAccessException::class.java)
        jdbc.update("DELETE FROM company_profile_change_proposal_items WHERE id=?", invalidShapeItemId)

        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET status='INVALIDATED',invalidation_reason='BUSINESS_NUMBER_CORRECTED',invalidated_at=?,updated_at=? WHERE id=?",
            LATER,
            LATER,
            invalidatedItemId,
        )
        assertThat(
            jdbc.update(
                "UPDATE company_profile_change_proposals SET status='INVALIDATED',updated_at=? WHERE id=?",
                LATER,
                invalidatedProposalId,
            ),
        ).isEqualTo(1)

        val mixedCompanyId = insertCompany(MIXED_PROPOSAL_NUMBER, "혼합 제안 회사")
        val mixedRunId = UUID.randomUUID()
        insertRun(mixedRunId, "ADMIN_REFRESH", companyId = mixedCompanyId)
        val mixedStepId = insertStep(mixedRunId, "NARA_REGISTERED_INDUSTRIES")
        val mixedSource = insertNaraObservation(mixedRunId, mixedStepId, order = 1, industryId = invalidatedSource.industryId)
        val mixedProposalId = insertIndustryProposal(mixedSource, mixedCompanyId)
        val mixedInvalidatedItemId = insertIndustryProposalItem(mixedProposalId, mixedSource, mixedCompanyId, "PENDING", "c")
        val mixedSupersededItemId = insertIndustryProposalItem(mixedProposalId, mixedSource, mixedCompanyId, "PENDING", "d")

        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET status='INVALIDATED',invalidation_reason='BUSINESS_NUMBER_CORRECTED',invalidated_at=?,updated_at=? WHERE id=?",
            LATER,
            LATER,
            mixedInvalidatedItemId,
        )
        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET status='SUPERSEDED',superseded_by_run_id=?,updated_at=? WHERE id=?",
            mixedRunId,
            LATER,
            mixedSupersededItemId,
        )
        assertThat(
            jdbc.update("UPDATE company_profile_change_proposals SET status='DECIDED',updated_at=? WHERE id=?", LATER, mixedProposalId),
        ).isEqualTo(1)
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "v98-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(
        businessNumber: String,
        name: String,
    ): Long {
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,verification_status,created_at,updated_at) VALUES ('CLIENT',?,?,'UNVERIFIED',?,?) RETURNING id",
                    Long::class.java,
                    name,
                    businessNumber,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,unverified_company_id,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?,?)",
            businessNumber,
            id,
            NOW,
            NOW,
        )
        return id
    }

    private fun insertConnection(
        businessNumber: String,
        ownerAccountId: Long = accountId,
    ): UUID {
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,created_at,updated_at) VALUES (?,'UNVERIFIED',?,?) ON CONFLICT (business_number) DO NOTHING",
            businessNumber,
            NOW,
            NOW,
        )
        return UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO account_business_connections(id,account_id,business_number,status,source,connected_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE','NUMBER_ONLY',?,?,?)",
                id,
                ownerAccountId,
                businessNumber,
                NOW,
                NOW,
                NOW,
            )
        }
    }

    private fun insertRun(
        id: UUID,
        trigger: String,
        companyId: Long? = null,
        connectionId: UUID? = null,
        businessNumber: String? = null,
    ) {
        val columns = if (businessNumber == null) "" else ",business_number"
        val value = if (businessNumber == null) "" else ",?"
        val arguments =
            mutableListOf<Any?>(id, connectionId, companyId, accountId, trigger, NOW, NOW).apply {
                if (businessNumber != null) add(businessNumber)
            }
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,account_business_connection_id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,created_at,updated_at$columns) VALUES (?,?,?, ?,?,'PENDING',3,0,?,?$value)",
            *arguments.toTypedArray(),
        )
    }

    private fun insertStep(
        runId: UUID,
        type: String,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,next_attempt_at,created_at,updated_at) VALUES (?,? ,?,'PENDING',0,?,?,?)",
                id,
                runId,
                type,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertNaraSource(): NaraSource {
        val stepId = insertStep(ADMIN_RUN_ID, "NARA_REGISTERED_INDUSTRIES")
        return insertNaraObservation(ADMIN_RUN_ID, stepId, 1)
    }

    private fun insertNaraObservation(
        runId: UUID,
        stepId: UUID,
        order: Int,
        industryId: Long? = null,
    ): NaraSource {
        val resolvedIndustryId =
            industryId ?: requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO industries(code,name,is_active) VALUES (?, ?, TRUE) RETURNING id",
                    Long::class.java,
                    (1000 + order).toString(),
                    "정정 업종 $order",
                ),
            )
        val observationId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_industry_observations(run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at) VALUES (?,?,?,? ,?,FALSE,?,'RESOLVED','CURRENT_CODE',?,?,?) RETURNING id",
                    Long::class.java,
                    runId,
                    stepId,
                    order,
                    (1000 + order).toString(),
                    "정정 업종 $order",
                    "정정업종$order",
                    resolvedIndustryId,
                    NOW,
                    NOW,
                ),
            )
        return NaraSource(runId, stepId, observationId, resolvedIndustryId)
    }

    private fun insertAutomaticIndustry(
        source: NaraSource,
        deletedAt: OffsetDateTime?,
        primary: Boolean = false,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_at,version,source_run_id,source_step_id,source_observation_id,created_at,updated_at,deleted_at) VALUES (?,?,?,'AUTO_INITIAL',?,1,?,?,?,?,?,?) RETURNING id",
                Long::class.java,
                companyId,
                source.industryId,
                primary,
                NOW,
                source.runId,
                source.stepId,
                source.observationId,
                NOW,
                NOW,
                deletedAt,
            ),
        )

    private fun insertIndustryHistory(
        membershipId: Long,
        source: NaraSource,
        action: String,
        version: Long,
        beforeActive: Boolean,
        afterActive: Boolean,
        beforePrimary: Boolean = false,
        afterPrimary: Boolean = false,
    ) {
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,?,?,?,?,?,?,'AUTO_INITIAL',?,?,?,?,?)",
            membershipId,
            companyId,
            source.industryId,
            action,
            beforeActive,
            afterActive,
            beforePrimary,
            afterPrimary,
            version,
            source.runId,
            source.stepId,
            source.observationId,
            if (version == 1L) NOW else LATER,
            if (version == 1L) NOW else LATER,
        )
    }

    private fun insertReportSource(
        industryId: Long? = null,
        snapshotDate: LocalDate = SNAPSHOT_DATE,
        amount: Int = 100,
        certificationStatus: String = "YES",
    ): ReportSource {
        val snapshotId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,'v98.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
            snapshotId,
            "v98-${UUID.randomUUID()}",
            snapshotDate,
            "a".repeat(64),
            NOW,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                    Long::class.java,
                    snapshotId,
                    COMPANY_NUMBER,
                    NOW,
                ),
            )
        val resolvedIndustryId =
            industryId ?: requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO industries(code,name,is_active) VALUES (?, '공사 역량 업종',TRUE) RETURNING id",
                    Long::class.java,
                    (3000 + snapshotSequence++).toString(),
                ),
            )
        val capabilityObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint,raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,mapping_status,target_industry_id,created_at) VALUES (?,1,?,'토공사업','토공사업',?,?, 'CURRENT_NAME',?,?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    UUID
                        .randomUUID()
                        .toString()
                        .replace("-", "")
                        .repeat(2),
                    amount.toString(),
                    amount,
                    resolvedIndustryId,
                    NOW,
                ),
            )
        val certificationObservationId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,1,'WOMEN_OWNED',?,?,?) RETURNING id",
                    Long::class.java,
                    reportCompanyId,
                    if (certificationStatus == "YES") "Y" else "N",
                    certificationStatus,
                    NOW,
                ),
            )
        return ReportSource(snapshotId, snapshotDate, resolvedIndustryId, capabilityObservationId, certificationObservationId)
    }

    private fun insertAutomaticCapability(source: ReportSource): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,source_snapshot_date,value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,?,'토공사업','토공사',100,?,'AUTO_INITIAL',?,?,1,TRUE,?,?,?)",
                id,
                companyId,
                source.industryId,
                SNAPSHOT_DATE,
                source.snapshotId,
                source.capabilityObservationId,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertAutomaticCertification(source: ReportSource): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,'WOMEN_OWNED','YES','AUTO_INITIAL',?,?,?,1,TRUE,?,?,?)",
                id,
                companyId,
                source.snapshotId,
                source.certificationObservationId,
                SNAPSHOT_DATE,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertCapabilityHistory(
        id: UUID,
        source: ReportSource,
        action: String,
        version: Long,
        beforeAmount: Int?,
        afterAmount: Int?,
    ) {
        jdbc.update(
            "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,before_amount_krw,after_amount_krw,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,'토공사업',?,?,?,?,'AUTO_INITIAL',?,?,?,?)",
            id,
            companyId,
            source.industryId,
            action,
            beforeAmount,
            afterAmount,
            version,
            source.snapshotId,
            source.capabilityObservationId,
            if (version == 1L) NOW else LATER,
            if (version == 1L) NOW else LATER,
        )
    }

    private fun insertCertificationHistory(
        id: UUID,
        source: ReportSource,
        action: String,
        version: Long,
        beforeStatus: String?,
        afterStatus: String?,
    ) {
        jdbc.update(
            "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,before_status,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,'WOMEN_OWNED',?,?,?,?,'AUTO_INITIAL',?,?,?,?)",
            id,
            companyId,
            action,
            beforeStatus,
            afterStatus,
            version,
            source.snapshotId,
            source.certificationObservationId,
            if (version == 1L) NOW else LATER,
            if (version == 1L) NOW else LATER,
        )
    }

    private fun closeCapabilityHistory(id: UUID) {
        jdbc.update(
            "UPDATE company_construction_capability_entry_history SET valid_to=? WHERE capability_entry_id=? AND valid_to IS NULL",
            LATER,
            id,
        )
    }

    private fun closeCertificationHistory(id: UUID) {
        jdbc.update(
            "UPDATE company_public_certification_value_history SET valid_to=? WHERE certification_value_id=? AND valid_to IS NULL",
            LATER,
            id,
        )
    }

    private fun insertPerformanceObservation(
        stepId: UUID,
        ownerCompanyId: Long?,
        periodEnd: LocalDate = LocalDate.of(2026, 8, 31),
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_procurement_performance_observations(id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,link_system_name,construction_contract_count,construction_contract_amount,observed_at,created_at) VALUES (?,?,?, ?,2026,'CURRENT_YTD',? ,?,'전체',1,100,?,?)",
                id,
                ownerCompanyId,
                ADMIN_RUN_ID,
                stepId,
                LocalDate.of(2026, 1, 1),
                periodEnd,
                NOW,
                NOW,
            )
        }

    private fun insertIndustryProposal(
        source: NaraSource,
        proposalCompanyId: Long,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_run_id,source_step_id,status,version,detected_at,created_at,updated_at) VALUES (?,?,'NARA_REGISTERED_INDUSTRIES',?,?,'PENDING',1,?,?,?)",
                id,
                proposalCompanyId,
                source.runId,
                source.stepId,
                NOW,
                NOW,
                NOW,
            )
        }

    private fun insertIndustryProposalItem(
        proposalId: UUID,
        source: NaraSource,
        proposalCompanyId: Long,
        status: String,
        key: String,
    ): UUID =
        UUID.randomUUID().also { id ->
            jdbc.update(
                "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key,expected_target_version,status,version,industry_item_type,industry_id,before_industry_present,after_industry_present,source_industry_observation_id,created_at,updated_at) VALUES (?,?,?,'INDUSTRY','ADD',?,0,?,1,'MEMBERSHIP',?,FALSE,TRUE,?,?,?)",
                id,
                proposalId,
                proposalCompanyId,
                key.repeat(64),
                status,
                source.industryId,
                source.observationId,
                NOW,
                NOW,
            )
        }

    private fun migrateToV99() {
        Flyway
            .configure()
            .dataSource(jdbc.dataSource)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion("99"))
            .load()
            .migrate()
    }

    private data class NaraSource(
        val runId: UUID,
        val stepId: UUID,
        val observationId: Long,
        val industryId: Long,
    )

    private data class ReportSource(
        val snapshotId: UUID,
        val snapshotDate: LocalDate,
        val industryId: Long,
        val capabilityObservationId: Long,
        val certificationObservationId: Long,
    )

    private companion object {
        const val COMPANY_NUMBER = "1234567890"
        const val SIGNUP_NUMBER = "0987654321"
        const val NEXT_SIGNUP_NUMBER = "1112223334"
        const val MIXED_PROPOSAL_NUMBER = "2223334445"
        val ADMIN_RUN_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000098")
        val SIGNUP_RUN_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000098")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-30T00:00:00Z")
        val LATER: OffsetDateTime = NOW.plusSeconds(1)
        val SNAPSHOT_DATE: LocalDate = LocalDate.of(2026, 8, 30)
        var snapshotSequence: Int = 0
    }
}
