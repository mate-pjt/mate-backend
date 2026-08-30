package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryObservationReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileLookupStatus
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileEnrichmentStepExecution
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompleteCompanyProfileEnrichmentStepService
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.NaraRegisteredIndustriesPreparation
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.SignupNaraCompanyBasicProfile
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryResolutionStatus
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraRegisteredIndustriesCompletionPersistenceTest {
    @Autowired
    private lateinit var transactionService: CompleteCompanyProfileEnrichmentStepService

    @Autowired
    private lateinit var observationReadPort: CompanyIndustryObservationReadPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `SIGNUP completion은 동결 observation만 남기고 company projection을 만들지 않는다`() {
        val accountId = insertAccount()
        val connectionId = insertConnection(accountId)
        val claim = insertProcessingSignupClaim(accountId, connectionId)

        assertThat(transactionService.complete(claim, signupPreparation(resolved("4989", representative = true)))).isTrue()

        assertThat(observationReadPort.findSuccessfulRun(claim.runId)).hasSize(1)
        assertThat(count("company_industry_projection_states", "last_run_id", claim.runId)).isZero()
        assertThat(count("company_profile_change_proposals", "source_run_id", claim.runId)).isZero()
        assertThat(
            jdbc.queryForMap(
                "SELECT lookup_status, company_name, representative_name FROM account_business_connection_company_profiles WHERE connection_id=?",
                connectionId,
            ),
        ).containsEntry("lookup_status", "REGISTERED")
            .containsEntry("company_name", "메이트건설")
            .containsEntry("representative_name", "대표자")
        assertThat(runStatus(claim.runId)).isEqualTo("COMPLETED")
    }

    @Test
    fun `ADMIN same-value Found는 old INDUSTRY pending만 supersede하고 legacy primary와 기본정보를 바꾸지 않는다`() {
        val companyId = insertCompany("preserved-company")
        val membershipId = insertMembership(companyId, industryId("4989"), primary = true)
        val accountId = insertAccount()
        val oldSource = insertCompletedAdminSource(accountId, companyId)
        val oldItemId = insertPendingIndustryRemove(companyId, oldSource, industryId("4991"))
        val claim = insertProcessingAdminClaim(accountId, companyId)

        assertThat(transactionService.complete(claim, preparation(resolved("4989", representative = true)))).isTrue()

        assertThat(itemStatus(oldItemId)).isEqualTo("SUPERSEDED")
        assertThat(countPendingIndustry(companyId)).isZero()
        assertThat(count("company_profile_change_proposals", "source_run_id", claim.runId)).isZero()
        assertThat(
            jdbc.queryForObject("SELECT is_primary FROM company_industries WHERE id=?", Boolean::class.java, membershipId),
        ).isTrue()
        assertThat(
            jdbc.queryForObject("SELECT company_name FROM companies WHERE id=?", String::class.java, companyId),
        ).isEqualTo("preserved-company")
        assertThat(count("company_industry_provenances", "source_run_id", claim.runId)).isEqualTo(1)
        assertThat(count("company_industry_representative_provenances", "source_run_id", claim.runId)).isEqualTo(1)
    }

    @Test
    fun `unresolved observation이 있으면 ADMIN Found도 membership REMOVE를 만들지 않는다`() {
        val companyId = insertCompany("unresolved-company")
        insertMembership(companyId, industryId("4989"), primary = false)
        insertMembership(companyId, industryId("4991"), primary = false)
        val claim = insertProcessingAdminClaim(insertAccount(), companyId)
        val preparation =
            preparation(
                resolved("4989", representative = false),
                unresolved("9999"),
            )

        assertThat(transactionService.complete(claim, preparation)).isTrue()

        assertThat(
            jdbc.queryForObject(
                """
                SELECT count(*)
                FROM company_profile_change_proposal_items
                WHERE company_id=? AND field_type='INDUSTRY'
                  AND industry_item_type='MEMBERSHIP' AND action='REMOVE'
                """.trimIndent(),
                Long::class.java,
                companyId,
            ),
        ).isZero()
        assertThat(count("company_industry_observations", "run_id", claim.runId)).isEqualTo(2)
        assertThat(count("company_industry_projection_states", "last_run_id", claim.runId)).isEqualTo(1)
    }

    @Test
    fun `ADMIN NO_DATA는 pending INDUSTRY와 projection cursor를 보존하고 step만 terminal 처리한다`() {
        val companyId = insertCompany("no-data-company")
        val accountId = insertAccount()
        val oldSource = insertCompletedAdminSource(accountId, companyId)
        val pendingItemId = insertPendingIndustryRemove(companyId, oldSource, industryId("4991"))
        insertProjectionCursor(companyId, oldSource, version = 7L)
        val claim = insertProcessingAdminClaim(accountId, companyId)

        assertThat(
            transactionService.complete(
                claim,
                CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
            ),
        ).isTrue()

        assertThat(itemStatus(pendingItemId)).isEqualTo("PENDING")
        assertThat(
            jdbc.queryForMap(
                "SELECT last_run_id, last_step_id, version FROM company_industry_projection_states WHERE company_id=?",
                companyId,
            ),
        ).containsEntry("last_run_id", oldSource.runId)
            .containsEntry("last_step_id", oldSource.stepId)
            .containsEntry("version", 7L)
        assertThat(count("company_industry_observations", "run_id", claim.runId)).isZero()
        assertThat(count("company_profile_change_proposals", "source_run_id", claim.runId)).isZero()
        assertThat(stepStatus(claim.stepId)).isEqualTo("NO_DATA")
    }

    @Test
    fun `apply 중 lease가 만료되면 terminal CAS 실패와 함께 observation proposal cursor가 모두 rollback된다`() {
        val companyId = insertCompany("lease-company")
        val claim = insertProcessingAdminClaim(insertAccount(), companyId)
        installObservationDelayTrigger()
        try {
            jdbc.update(
                """
                UPDATE company_profile_enrichment_steps
                SET lease_until=clock_timestamp() + INTERVAL '2 seconds'
                WHERE id=?
                """.trimIndent(),
                claim.stepId,
            )

            assertThatThrownBy {
                transactionService.complete(
                    claim,
                    preparation(resolved("4989", representative = false, registrationOrder = 2000)),
                )
            }.isInstanceOf(MateException::class.java)

            assertThat(count("company_industry_observations", "run_id", claim.runId)).isZero()
            assertThat(count("company_profile_change_proposals", "source_run_id", claim.runId)).isZero()
            assertThat(count("company_industry_projection_states", "last_run_id", claim.runId)).isZero()
            assertThat(count("company_industry_representative_states", "company_id", companyId)).isZero()
            assertThat(stepStatus(claim.stepId)).isEqualTo("PROCESSING")
            assertThat(runStatus(claim.runId)).isEqualTo("RUNNING")
        } finally {
            removeObservationDelayTrigger()
        }
    }

    private fun preparation(vararg observations: CompanyIndustryObservationCandidate) =
        NaraRegisteredIndustriesPreparation(
            observedAt = OffsetDateTime.now().minusSeconds(1),
            observations = observations.toList(),
        )

    private fun signupPreparation(vararg observations: CompanyIndustryObservationCandidate) =
        NaraRegisteredIndustriesPreparation(
            observedAt = OffsetDateTime.now().minusSeconds(1),
            observations = observations.toList(),
            signupProfile =
                SignupNaraCompanyBasicProfile(
                    SignupCompanyBasicProfileLookupStatus.REGISTERED,
                    "메이트건설",
                    "대표자",
                    "서울시",
                    "상세주소",
                    "02-0000-0000",
                    OffsetDateTime.now().minusSeconds(2),
                ),
        )

    private fun resolved(
        code: String,
        representative: Boolean,
        registrationOrder: Int = 1,
    ) = CompanyIndustryObservationCandidate(
        registrationOrder = registrationOrder,
        rawCode = code,
        rawName = industryName(code),
        representative = representative,
        normalizedSourceName = normalizedIndustryName(code),
        resolutionStatus = CompanyIndustryResolutionStatus.RESOLVED,
        resolutionKind = IndustryReferenceMatchMethod.CURRENT_CODE,
        matchedIndustryId = industryId(code),
        mappingId = null,
    )

    private fun unresolved(code: String) =
        CompanyIndustryObservationCandidate(
            registrationOrder = 2,
            rawCode = code,
            rawName = null,
            representative = false,
            normalizedSourceName = null,
            resolutionStatus = CompanyIndustryResolutionStatus.UNMAPPED,
            resolutionKind = null,
            matchedIndustryId = null,
            mappingId = null,
        )

    private fun insertProcessingAdminClaim(
        accountId: Long,
        companyId: Long,
    ): CompanyProfileEnrichmentStepClaim =
        insertProcessingClaim(
            accountId = accountId,
            trigger = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH,
            companyId = companyId,
            connectionId = null,
            completedSteps = 0,
        )

    private fun insertProcessingSignupClaim(
        accountId: Long,
        connectionId: UUID,
    ): CompanyProfileEnrichmentStepClaim =
        insertProcessingClaim(
            accountId = accountId,
            trigger = CompanyProfileEnrichmentTriggerType.SIGNUP,
            companyId = null,
            connectionId = connectionId,
            completedSteps = 2,
        )

    private fun insertProcessingClaim(
        accountId: Long,
        trigger: CompanyProfileEnrichmentTriggerType,
        companyId: Long?,
        connectionId: UUID?,
        completedSteps: Int,
    ): CompanyProfileEnrichmentStepClaim {
        val runId = UUID.randomUUID()
        val stepId = UUID.randomUUID()
        val leaseOwner = UUID.randomUUID()
        val now = OffsetDateTime.now()
        val createdAt = now.minusSeconds(3)
        val startedAt = now.minusSeconds(2)
        val attemptStartedAt = now.minusSeconds(1)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, account_business_connection_id, company_id, requested_by_account_id,
                 trigger_type, status, total_steps, completed_steps, started_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'RUNNING', 3, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            companyId,
            accountId,
            trigger.name,
            completedSteps,
            startedAt,
            createdAt,
            attemptStartedAt,
        )
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_steps
                (id, run_id, step_type, status, attempt_count, lease_owner, lease_until,
                 last_attempt_started_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', 'PROCESSING', 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            stepId,
            runId,
            leaseOwner,
            now.plusSeconds(30),
            attemptStartedAt,
            createdAt,
            attemptStartedAt,
        )
        if (completedSteps == 2) {
            insertTerminalStep(runId, "G2B_CAPABILITY_REPORT", "NO_DATA", now.minusNanos(2_000_000))
            insertTerminalStep(
                runId,
                "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
                "NO_DATA",
                now.minusNanos(1_000_000),
            )
        } else {
            insertPendingStep(runId, "G2B_CAPABILITY_REPORT", createdAt)
            insertPendingStep(runId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", createdAt)
        }
        return CompanyProfileEnrichmentStepClaim(
            stepId = stepId,
            runId = runId,
            type = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
            attemptCount = 1,
            leaseOwner = leaseOwner,
            triggerType = trigger,
            accountBusinessConnectionId = connectionId,
            companyId = companyId,
        )
    }

    private fun insertCompletedAdminSource(
        accountId: Long,
        companyId: Long,
    ): SourceFixture {
        val runId = UUID.randomUUID()
        val naraStepId = UUID.randomUUID()
        val completedAt = OffsetDateTime.now().minusMinutes(1)
        val createdAt = completedAt.minusSeconds(3)
        jdbc.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, company_id, requested_by_account_id, trigger_type, status, total_steps,
                 completed_steps, started_at, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ADMIN_REFRESH', 'COMPLETED', 3, 3, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            companyId,
            accountId,
            createdAt.plusSeconds(1),
            completedAt,
            createdAt,
            completedAt,
        )
        insertTerminalStep(runId, "NARA_REGISTERED_INDUSTRIES", "SUCCESS", completedAt.minusNanos(2_000_000), naraStepId)
        insertTerminalStep(runId, "G2B_CAPABILITY_REPORT", "NO_DATA", completedAt.minusNanos(1_000_000))
        insertTerminalStep(runId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "NO_DATA", completedAt)
        return SourceFixture(runId, naraStepId)
    }

    private fun insertTerminalStep(
        runId: UUID,
        type: String,
        status: String,
        completedAt: OffsetDateTime,
        stepId: UUID = UUID.randomUUID(),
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
            completedAt.minusSeconds(1),
            completedAt,
            completedAt.minusSeconds(2),
            completedAt,
        )
    }

    private fun insertPendingStep(
        runId: UUID,
        type: String,
        createdAt: OffsetDateTime,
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
            createdAt,
            createdAt,
            createdAt,
        )
    }

    private fun insertPendingIndustryRemove(
        companyId: Long,
        source: SourceFixture,
        industryId: Long,
    ): UUID {
        val proposalId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val now = OffsetDateTime.now().minusSeconds(30)
        jdbc.update(
            """
            INSERT INTO company_profile_change_proposals
                (id, company_id, source_type, source_run_id, source_step_id,
                 status, version, detected_at, created_at, updated_at)
            VALUES (?, ?, 'NARA_REGISTERED_INDUSTRIES', ?, ?, 'PENDING', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            companyId,
            source.runId,
            source.stepId,
            now,
            now,
            now,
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
            "d".repeat(64),
            industryId,
            now,
            now,
        )
        return itemId
    }

    private fun insertProjectionCursor(
        companyId: Long,
        source: SourceFixture,
        version: Long,
    ) {
        val now = OffsetDateTime.now().minusSeconds(30)
        jdbc.update(
            """
            INSERT INTO company_industry_projection_states
                (company_id, source, last_run_id, last_step_id, observed_at, version, created_at, updated_at)
            VALUES (?, 'NARA_REGISTERED_INDUSTRIES', ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            companyId,
            source.runId,
            source.stepId,
            now,
            version,
            now,
            now,
        )
    }

    private fun insertCompany(name: String): Long {
        val businessNumber = nextBusinessNumber()
        val companyId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type, company_name, business_number, representative_name, verification_status)
                    VALUES ('CONSTRUCTION', ?, ?, 'preserved-representative', 'LEGACY') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    name,
                    businessNumber,
                ),
            )
        val now = OffsetDateTime.now()
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,?,?)",
            businessNumber,
            companyId,
            now,
            now,
        )
        return companyId
    }

    private fun insertMembership(
        companyId: Long,
        industryId: Long,
        primary: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_industries(company_id, industry_id, is_primary)
                VALUES (?, ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                companyId,
                industryId,
                primary,
            ),
        )

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                "nara-completion-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertConnection(accountId: Long): UUID {
        val businessNumber = nextBusinessNumber()
        val now = OffsetDateTime.now()
        jdbc.update(
            """
            INSERT INTO business_identities(business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            """.trimIndent(),
            businessNumber,
            now,
            now,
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
            now,
            now,
            now,
        )
        return connectionId
    }

    private fun industryId(code: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun industryName(code: String): String =
        requireNotNull(jdbc.queryForObject("SELECT name FROM industries WHERE code=?", String::class.java, code))

    private fun normalizedIndustryName(code: String): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT normalized_name FROM industries WHERE code=?",
                String::class.java,
                code,
            ),
        )

    private fun count(
        table: String,
        column: String,
        value: Any,
    ): Long = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE $column=?", Long::class.java, value))

    private fun countPendingIndustry(companyId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                SELECT count(*) FROM company_profile_change_proposal_items
                WHERE company_id=? AND field_type='INDUSTRY' AND status='PENDING'
                """.trimIndent(),
                Long::class.java,
                companyId,
            ),
        )

    private fun itemStatus(itemId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_change_proposal_items WHERE id=?",
                String::class.java,
                itemId,
            ),
        )

    private fun runStatus(runId: UUID): String =
        requireNotNull(
            jdbc.queryForObject("SELECT status FROM company_profile_enrichment_runs WHERE id=?", String::class.java, runId),
        )

    private fun stepStatus(stepId: UUID): String =
        requireNotNull(
            jdbc.queryForObject("SELECT status FROM company_profile_enrichment_steps WHERE id=?", String::class.java, stepId),
        )

    private fun installObservationDelayTrigger() {
        jdbc.execute(
            """
            CREATE OR REPLACE FUNCTION slice6_test_delay_observation() RETURNS trigger
            AS 'BEGIN IF NEW.registration_order = 2000 THEN PERFORM pg_sleep(3.0); END IF; RETURN NEW; END'
            LANGUAGE plpgsql
            """.trimIndent(),
        )
        jdbc.execute(
            """
            CREATE TRIGGER slice6_test_delay_observation_trigger
            BEFORE INSERT ON company_industry_observations
            FOR EACH ROW EXECUTE FUNCTION slice6_test_delay_observation()
            """.trimIndent(),
        )
    }

    private fun removeObservationDelayTrigger() {
        jdbc.execute("DROP TRIGGER IF EXISTS slice6_test_delay_observation_trigger ON company_industry_observations")
        jdbc.execute("DROP FUNCTION IF EXISTS slice6_test_delay_observation()")
    }

    private fun nextBusinessNumber(): String =
        UUID
            .randomUUID()
            .mostSignificantBits
            .toULong()
            .toString()
            .takeLast(10)
            .padStart(10, '0')

    private data class SourceFixture(
        val runId: UUID,
        val stepId: UUID,
    )
}
