package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalItemCreateCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalValueReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyIndustryProposalCommand
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionOutcome
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionService
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservation
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeStatus
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryResolutionStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyIndustryProposalDecisionPersistenceTest {
    @Autowired
    private lateinit var decisionStatePort: CompanyProfileProposalDecisionPersistencePort

    @Autowired
    private lateinit var aggregatePort: CompanyProfileProposalAggregatePersistencePort

    @Autowired
    private lateinit var capabilityDecisionPort: CompanyCapabilityProposalDecisionPort

    @Autowired
    private lateinit var certificationDecisionPort: CompanyCertificationProposalDecisionPort

    @Autowired
    private lateinit var membershipDecisionPort: CompanyIndustryMembershipProposalDecisionPort

    @Autowired
    private lateinit var representativeDecisionPort: CompanyIndustryRepresentativeProposalDecisionPort

    @Autowired
    private lateinit var proposalPort: CompanyIndustryProposalPersistencePort

    @Autowired
    private lateinit var representativeState: CompanyIndustryRepresentativePersistenceAdapter

    @Autowired
    private lateinit var queryPort: CompanyProfileProposalQueryPort

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var dsl: DSLContext

    private val createdCompanyIds = linkedSetOf<Long>()
    private val createdAccountIds = linkedSetOf<Long>()

    @AfterEach
    fun cleanOwnedFixtures() {
        transactionTemplate.executeWithoutResult {
            createdCompanyIds.forEach { companyId ->
                jdbc.update("DELETE FROM company_profile_change_proposal_items WHERE company_id=?", companyId)
            }
            createdCompanyIds.forEach { companyId ->
                jdbc.update("DELETE FROM company_profile_change_proposals WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industry_representative_provenances WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industry_representative_history WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industry_representative_states WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industry_provenances WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industry_history WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industries WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM company_industry_projection_states WHERE company_id=?", companyId)
            }
            createdCompanyIds.forEach { companyId ->
                jdbc.update(
                    "DELETE FROM company_industry_observations WHERE run_id IN " +
                        "(SELECT id FROM company_profile_enrichment_runs WHERE company_id=?)",
                    companyId,
                )
                jdbc.update(
                    "DELETE FROM company_profile_enrichment_run_requests WHERE run_id IN " +
                        "(SELECT id FROM company_profile_enrichment_runs WHERE company_id=?)",
                    companyId,
                )
                jdbc.update(
                    "DELETE FROM company_profile_enrichment_steps WHERE run_id IN " +
                        "(SELECT id FROM company_profile_enrichment_runs WHERE company_id=?)",
                    companyId,
                )
                jdbc.update("DELETE FROM company_profile_enrichment_runs WHERE company_id=?", companyId)
                jdbc.update("DELETE FROM business_identities WHERE verified_company_id=?", companyId)
                jdbc.update("DELETE FROM companies WHERE id=?", companyId)
            }
            createdAccountIds.forEach { accountId -> jdbc.update("DELETE FROM accounts WHERE id=?", accountId) }
        }
        createdCompanyIds.clear()
        createdAccountIds.clear()
    }

    @Test
    fun `membership ADD와 representative SELECTED를 함께 ACCEPT하면 authoritative state만 선택된다`() {
        val fixture = fixture(withSelectedMembership = false)
        val observationId = insertObservation(fixture, representative = true)
        val membershipItemId = UUID.randomUUID()
        val representativeItemId = UUID.randomUUID()
        insertProposal(
            fixture,
            listOf(
                CompanyIndustryMembershipProposalItemCreateCommand(
                    membershipItemId,
                    CompanyProfileProposalPolicy.industryMembershipTargetKey(fixture.industryId),
                    0L,
                    CompanyProfileChangeAction.ADD,
                    fixture.industryId,
                    observationId,
                ),
                CompanyIndustryRepresentativeProposalItemCreateCommand(
                    representativeItemId,
                    CompanyProfileProposalPolicy.industryRepresentativeTargetKey(),
                    1L,
                    CompanyIndustryRepresentativeStatus.UNDETERMINED,
                    null,
                    CompanyIndustryRepresentativeStatus.SELECTED,
                    fixture.industryId,
                    observationId,
                ),
            ),
        )

        val databaseFloor = databaseTime()
        val lifecycleFloor = proposalLifecycleFloor(fixture.proposalId)
        val outcome = decide(fixture, membershipItemId, representativeItemId)

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val membership =
            jdbc.queryForMap(
                "SELECT id,is_primary,value_source,version,deleted_at FROM company_industries WHERE company_id=? AND industry_id=?",
                fixture.companyId,
                fixture.industryId,
            )
        assertThat(membership)
            .containsEntry("is_primary", false)
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("version", 1L)
            .containsEntry("deleted_at", null)
        assertThat(
            jdbc.queryForMap(
                "SELECT representative_status,selected_company_industry_id,value_source,version FROM company_industry_representative_states WHERE company_id=?",
                fixture.companyId,
            ),
        ).containsEntry("representative_status", "SELECTED")
            .containsEntry("selected_company_industry_id", membership["id"])
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("version", 2L)
        assertThat(itemStatuses(fixture.proposalId)).containsExactly("ACCEPTED", "ACCEPTED")
        val decisionTimes = industryDecisionTimes(fixture)
        assertThat(databaseFloor.toInstant()).isAfter(Instant.EPOCH)
        assertThat(decisionTimes).allMatch { !it.isBefore(databaseFloor) }
        assertThat(decisionTimes).allMatch { !it.isBefore(lifecycleFloor) }
        assertThat(decisionTimes.distinct()).hasSize(1)
    }

    @Test
    fun `가입 source로 생성한 INITIAL 대표 이력은 실제 proposal ACCEPT에서 닫히고 다음 이력으로 연결된다`() {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val industryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        insertLegacyMembership(companyId, industryId, accountId)
        val membershipId =
            required(
                jdbc.queryForObject(
                    "SELECT id FROM company_industries WHERE company_id=? AND industry_id=? AND deleted_at IS NULL",
                    Long::class.java,
                    companyId,
                    industryId,
                ),
            )
        val runId = UUID.randomUUID()
        val stepId = insertCompletedRun(companyId, accountId, runId)
        val fixture = Fixture(accountId, companyId, industryId, runId, stepId, UUID.randomUUID())
        val observationId = insertObservation(fixture, representative = true)
        val observation =
            CompanyIndustryObservation(
                id = observationId,
                runId = runId,
                stepId = stepId,
                candidate =
                    CompanyIndustryObservationCandidate(
                        registrationOrder = 1,
                        rawCode = "4989",
                        rawName = "토공사업",
                        representative = true,
                        normalizedSourceName = "토공사업",
                        resolutionStatus = CompanyIndustryResolutionStatus.RESOLVED,
                        resolutionKind = IndustryReferenceMatchMethod.CURRENT_CODE,
                        matchedIndustryId = industryId,
                        mappingId = null,
                    ),
                observedAt = NOW,
            )
        transactionTemplate.executeWithoutResult {
            representativeState.initializeFromSignupSource(
                dsl,
                companyId,
                runId,
                stepId,
                CompanyIndustryRepresentativeCandidate(CompanyIndustryRepresentativeStatus.SELECTED, industryId, observation),
                membershipId,
                NOW,
            )
        }
        val representativeItemId = UUID.randomUUID()
        insertProposal(
            fixture,
            listOf(
                CompanyIndustryRepresentativeProposalItemCreateCommand(
                    representativeItemId,
                    CompanyProfileProposalPolicy.industryRepresentativeTargetKey(),
                    1L,
                    CompanyIndustryRepresentativeStatus.SELECTED,
                    industryId,
                    CompanyIndustryRepresentativeStatus.SELECTED,
                    industryId,
                    observationId,
                ),
            ),
        )

        assertThat(decide(fixture, representativeItemId)).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(
            jdbc.queryForList(
                """
                SELECT action, before_status, after_status, resulting_version, value_source, valid_to IS NULL AS open
                FROM company_industry_representative_history
                WHERE company_id=?
                ORDER BY resulting_version
                """.trimIndent(),
                companyId,
            ),
        ).containsExactly(
            mapOf(
                "action" to "INITIAL",
                "before_status" to null,
                "after_status" to "SELECTED",
                "resulting_version" to 1L,
                "value_source" to "AUTO_INITIAL",
                "open" to false,
            ),
            mapOf(
                "action" to "UPDATE",
                "before_status" to "SELECTED",
                "after_status" to "SELECTED",
                "resulting_version" to 2L,
                "value_source" to "ADMIN_ACCEPTED_EXTERNAL",
                "open" to true,
            ),
        )
    }

    @Test
    fun `selected membership REMOVE만 ACCEPT하면 final state conflict로 모든 write를 거부한다`() {
        val fixture = fixture(withSelectedMembership = true)
        val itemId = UUID.randomUUID()
        insertProposal(
            fixture,
            listOf(
                CompanyIndustryMembershipProposalItemCreateCommand(
                    itemId,
                    CompanyProfileProposalPolicy.industryMembershipTargetKey(fixture.industryId),
                    1L,
                    CompanyProfileChangeAction.REMOVE,
                    fixture.industryId,
                    null,
                ),
            ),
        )

        val outcome = decide(fixture, itemId)

        assertThat(outcome).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(
                CompanyProfileProposalConflictReason.INDUSTRY_FINAL_STATE_CONFLICT,
            ),
        )
        assertThat(
            jdbc.queryForMap(
                "SELECT is_primary,value_source,version,deleted_at FROM company_industries WHERE company_id=? AND industry_id=?",
                fixture.companyId,
                fixture.industryId,
            ),
        ).containsEntry("is_primary", true)
            .containsEntry("value_source", "USER_CONFIRMED")
            .containsEntry("version", 1L)
            .containsEntry("deleted_at", null)
        assertThat(
            jdbc.queryForMap(
                "SELECT representative_status,version FROM company_industry_representative_states WHERE company_id=?",
                fixture.companyId,
            ),
        ).containsEntry("representative_status", "SELECTED")
            .containsEntry("version", 1L)
        assertThat(itemStatuses(fixture.proposalId)).containsExactly("PENDING")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industry_provenances WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
    }

    @Test
    fun `representative proposal 조회는 before after current 업종 이름을 각 source에서 읽는다`() {
        val fixture = representativeChangeFixture()
        val currentIndustryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val observationId = insertObservation(fixture, representative = true)
        val membershipItemId = UUID.randomUUID()
        val representativeItemId = UUID.randomUUID()
        insertProposal(
            fixture,
            listOf(
                CompanyIndustryMembershipProposalItemCreateCommand(
                    membershipItemId,
                    CompanyProfileProposalPolicy.industryMembershipTargetKey(fixture.industryId),
                    0L,
                    CompanyProfileChangeAction.ADD,
                    fixture.industryId,
                    observationId,
                ),
                CompanyIndustryRepresentativeProposalItemCreateCommand(
                    representativeItemId,
                    CompanyProfileProposalPolicy.industryRepresentativeTargetKey(),
                    1L,
                    CompanyIndustryRepresentativeStatus.SELECTED,
                    currentIndustryId,
                    CompanyIndustryRepresentativeStatus.SELECTED,
                    fixture.industryId,
                    observationId,
                ),
            ),
        )

        val proposal = required(queryPort.findOne(fixture.companyId, fixture.proposalId))

        val expectedOrder =
            listOf(
                CompanyProfileProposalPolicy.industryMembershipTargetKey(fixture.industryId) to membershipItemId,
                CompanyProfileProposalPolicy.industryRepresentativeTargetKey() to representativeItemId,
            ).sortedBy { it.first }.map { it.second }
        assertThat(proposal.items.map { it.itemId }).containsExactlyElementsOf(expectedOrder)
        val representative = proposal.items.first { it.itemId == representativeItemId }
        val before = representative.beforeValue as CompanyProfileProposalValueReadModel.IndustryRepresentative
        val after = representative.afterValue as CompanyProfileProposalValueReadModel.IndustryRepresentative
        val current = representative.currentValue as CompanyProfileProposalValueReadModel.IndustryRepresentative
        assertThat(before.industryId).isEqualTo(currentIndustryId)
        assertThat(before.industryName).isEqualTo(industryName(currentIndustryId))
        assertThat(after.industryId).isEqualTo(fixture.industryId)
        assertThat(after.industryName).isEqualTo(industryName(fixture.industryId))
        assertThat(current.industryId).isEqualTo(currentIndustryId)
        assertThat(current.industryName).isEqualTo(industryName(currentIndustryId))
    }

    @Test
    fun `membership source observation이 다른 run 소속이면 apply 전에 거부한다`() {
        val fixture = fixture(withSelectedMembership = false)
        val ownObservationId = insertObservation(fixture, representative = false)
        val foreignFixture = fixture(withSelectedMembership = false)
        val foreignObservationId = insertObservation(foreignFixture, representative = false)
        val itemId = UUID.randomUUID()
        insertProposal(
            fixture,
            listOf(
                CompanyIndustryMembershipProposalItemCreateCommand(
                    itemId,
                    CompanyProfileProposalPolicy.industryMembershipTargetKey(fixture.industryId),
                    0L,
                    CompanyProfileChangeAction.ADD,
                    fixture.industryId,
                    ownObservationId,
                ),
            ),
        )
        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET source_industry_observation_id=? WHERE id=?",
            foreignObservationId,
            itemId,
        )

        assertThrows<MateException> { decide(fixture, itemId) }

        assertThat(itemStatuses(fixture.proposalId)).containsExactly("PENDING")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_industries WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
    }

    private fun fixture(withSelectedMembership: Boolean): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val industryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        if (withSelectedMembership) insertLegacyMembership(companyId, industryId, accountId)
        transactionTemplate.executeWithoutResult { representativeState.lockOrCreate(companyId, NOW) }
        val runId = UUID.randomUUID()
        val stepId = insertCompletedRun(companyId, accountId, runId)
        return Fixture(accountId, companyId, industryId, runId, stepId, UUID.randomUUID())
    }

    private fun representativeChangeFixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val currentIndustryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))
        val targetIndustryId = required(jdbc.queryForObject("SELECT id FROM industries WHERE code='4991'", Long::class.java))
        insertLegacyMembership(companyId, currentIndustryId, accountId)
        transactionTemplate.executeWithoutResult { representativeState.lockOrCreate(companyId, NOW) }
        val runId = UUID.randomUUID()
        val stepId = insertCompletedRun(companyId, accountId, runId)
        return Fixture(accountId, companyId, targetIndustryId, runId, stepId, UUID.randomUUID())
    }

    private fun insertProposal(
        fixture: Fixture,
        items: List<kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryProposalItemCreateCommand>,
    ) {
        transactionTemplate.executeWithoutResult {
            proposalPort.insert(
                InsertCompanyIndustryProposalCommand(
                    fixture.proposalId,
                    fixture.companyId,
                    fixture.runId,
                    fixture.stepId,
                    null,
                    items,
                    NOW,
                ),
            )
        }
    }

    private fun insertObservation(
        fixture: Fixture,
        representative: Boolean,
    ): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO company_industry_observations(run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at) VALUES (?,?,1,'4989','토공사업',?,'토공사업','RESOLVED','CURRENT_CODE',?,?,?) RETURNING id",
                Long::class.java,
                fixture.runId,
                fixture.stepId,
                representative,
                fixture.industryId,
                NOW,
                NOW,
            ),
        )

    private fun insertLegacyMembership(
        companyId: Long,
        industryId: Long,
        accountId: Long,
    ) {
        val membershipId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO company_industries(company_id,industry_id,is_primary,value_source,confirmed_by_account_id,confirmed_at,version,created_at,updated_at) VALUES (?,?,TRUE,'USER_CONFIRMED',?,?,1,?,?) RETURNING id",
                    Long::class.java,
                    companyId,
                    industryId,
                    accountId,
                    NOW,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active,after_active,before_primary,after_primary,resulting_version,value_source,valid_from,created_at) VALUES (?,?,?,'LEGACY_BASELINE',NULL,TRUE,NULL,TRUE,1,'USER_CONFIRMED',?,?)",
            membershipId,
            companyId,
            industryId,
            NOW,
            NOW,
        )
    }

    private fun insertCompletedRun(
        companyId: Long,
        accountId: Long,
        runId: UUID,
    ): UUID {
        jdbc.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status,total_steps,completed_steps,started_at,completed_at,created_at,updated_at) VALUES (?,?,?,'ADMIN_REFRESH','COMPLETED',3,3,?,?,?,?)",
            runId,
            companyId,
            accountId,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val naraStepId = UUID.randomUUID()
        listOf("NARA_REGISTERED_INDUSTRIES", "G2B_CAPABILITY_REPORT", "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
            .forEachIndexed { index, type ->
                jdbc.update(
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,?,?,1,?,?,?,?)",
                    if (index == 0) naraStepId else UUID.randomUUID(),
                    runId,
                    type,
                    if (index == 0) "SUCCESS" else "NO_DATA",
                    NOW,
                    NOW,
                    NOW,
                    NOW,
                )
            }
        return naraStepId
    }

    private fun decide(
        fixture: Fixture,
        vararg itemIds: UUID,
    ): CompanyProfileProposalDecisionTransactionOutcome =
        required(
            transactionTemplate.execute {
                fixedPastDecisionTransaction().decide(
                    fixture.accountId,
                    fixture.companyId,
                    fixture.proposalId,
                    itemIds.map { CompanyProfileProposalItemDecisionCommand(it, CompanyProfileProposalDecision.ACCEPT, 1L) },
                )
            },
        )

    private fun fixedPastDecisionTransaction(): CompanyProfileProposalDecisionTransactionService =
        CompanyProfileProposalDecisionTransactionService(
            mock(CompanyAuthorizationUseCase::class.java),
            decisionStatePort,
            aggregatePort,
            capabilityDecisionPort,
            certificationDecisionPort,
            membershipDecisionPort,
            representativeDecisionPort,
            Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
        )

    private fun itemStatuses(proposalId: UUID): List<String> =
        jdbc.queryForList(
            "SELECT status FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY field_type,target_key,id",
            String::class.java,
            proposalId,
        )

    private fun databaseTime(): OffsetDateTime = required(jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime::class.java))

    private fun proposalLifecycleFloor(proposalId: UUID): OffsetDateTime =
        required(
            jdbc.queryForObject(
                """
                SELECT max(lifecycle_floor)
                FROM (
                    SELECT GREATEST(created_at, updated_at) AS lifecycle_floor
                    FROM company_profile_change_proposals WHERE id=?
                    UNION ALL
                    SELECT GREATEST(created_at, updated_at) AS lifecycle_floor
                    FROM company_profile_change_proposal_items WHERE proposal_id=?
                ) locked_rows
                """.trimIndent(),
                OffsetDateTime::class.java,
                proposalId,
                proposalId,
            ),
        )

    private fun industryDecisionTimes(fixture: Fixture): List<OffsetDateTime> =
        listOf(
            required(
                jdbc.queryForObject(
                    "SELECT confirmed_at FROM company_industries WHERE company_id=? AND industry_id=?",
                    OffsetDateTime::class.java,
                    fixture.companyId,
                    fixture.industryId,
                ),
            ),
            required(
                jdbc.queryForObject(
                    "SELECT valid_from FROM company_industry_history " +
                        "WHERE company_id=? AND industry_id=? AND value_source='ADMIN_ACCEPTED_EXTERNAL'",
                    OffsetDateTime::class.java,
                    fixture.companyId,
                    fixture.industryId,
                ),
            ),
            required(
                jdbc.queryForObject(
                    "SELECT confirmed_at FROM company_industry_representative_states WHERE company_id=?",
                    OffsetDateTime::class.java,
                    fixture.companyId,
                ),
            ),
            required(
                jdbc.queryForObject(
                    "SELECT valid_from FROM company_industry_representative_history " +
                        "WHERE company_id=? AND value_source='ADMIN_ACCEPTED_EXTERNAL'",
                    OffsetDateTime::class.java,
                    fixture.companyId,
                ),
            ),
            required(
                jdbc.queryForObject(
                    "SELECT updated_at FROM company_profile_change_proposals WHERE id=?",
                    OffsetDateTime::class.java,
                    fixture.proposalId,
                ),
            ),
        ) +
            jdbc.queryForList(
                "SELECT decided_at FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY id",
                OffsetDateTime::class.java,
                fixture.proposalId,
            )

    private fun industryName(industryId: Long): String =
        required(jdbc.queryForObject("SELECT name FROM industries WHERE id=?", String::class.java, industryId))

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "industry-decision-${UUID.randomUUID()}@example.com",
            ),
        ).also(createdAccountIds::add)

    private fun insertCompany(): Long {
        val businessNumber =
            UUID
                .randomUUID()
                .toString()
                .filter(Char::isDigit)
                .padEnd(10, '1')
                .take(10)
        val companyId =
            required(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','industry-decision',?,'representative','LEGACY') RETURNING id",
                    Long::class.java,
                    businessNumber,
                ),
            )
        jdbc.update(
            "INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at) " +
                "VALUES (?,'VERIFIED',?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
            businessNumber,
            companyId,
        )
        createdCompanyIds += companyId
        return companyId
    }

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val industryId: Long,
        val runId: UUID,
        val stepId: UUID,
        val proposalId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1)
    }
}
