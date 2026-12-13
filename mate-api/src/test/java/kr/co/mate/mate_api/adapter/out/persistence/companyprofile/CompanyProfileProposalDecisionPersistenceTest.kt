package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companymerge.CompanyMergeManualSettingsTransferWriter
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalValueResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.DeleteCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionOutcome
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionService
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalResultMapper
import kr.co.mate.mate_api.application.service.companyprofile.report.SyntheticProcurementCompanyReportFixture
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyCapabilityProposalField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatusPolicy
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyProfileProposalDecisionPersistenceTest {
    @Autowired
    private lateinit var ingestUseCase: IngestProcurementCompanyReportUseCase

    @Autowired
    private lateinit var projectionUseCase: ProjectCompanyProfileFromReportUseCase

    @Autowired
    private lateinit var decisionStatePort: CompanyProfileProposalDecisionPersistencePort

    @Autowired
    private lateinit var proposalQuery: CompanyProfileProposalQueryPort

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
    private lateinit var capabilityQuery: CompanyConstructionCapabilityReadPort

    @Autowired
    private lateinit var capabilityManual: CompanyCapabilityManualPersistenceAdapter

    @Autowired
    private lateinit var manualTransfer: CompanyMergeManualSettingsTransferWriter

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `평가액만 수락한 뒤 남은 대표면허를 다시 읽어 수락하면 각 시점의 이력과 한 개의 근거가 남는다`() {
        val fixture = reportProposal(initialRepresentative = "N", nextRepresentative = "Y", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        val certification = certificationItem(fixture.proposalId)
        val amountOnly = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.AMOUNT_KRW)
        assertThat(readCapability(fixture, item.id).canSelectCapabilityFields).isTrue()

        assertThat(decide(fixture, listOf(amountOnly, accept(certification))))
            .isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)

        val remaining = readCapability(fixture, item.id)
        assertThat(remaining.status).isEqualTo(CompanyProfileProposalItemStatus.PENDING)
        assertThat(remaining.version).isEqualTo(item.version + 1L)
        assertThat(remaining.currentTargetVersion).isEqualTo(2L)
        assertThat(remaining.canSelectCapabilityFields).isFalse()
        assertThat(remaining.decidedAt).isNull()
        assertThat(remaining.beforeValue).isEqualTo(CompanyProfileProposalValueResult.Capability(BigDecimal("200"), false, null))
        assertThat(remaining.currentValue).isEqualTo(remaining.beforeValue)
        assertThat(remaining.afterValue).isEqualTo(CompanyProfileProposalValueResult.Capability(BigDecimal("200"), true, null))
        assertThat(itemStatus(certification.id)).isEqualTo("ACCEPTED")
        assertThat(
            jdbc.queryForMap(
                "SELECT before_value->>'amountKrw' AS amount, before_value->>'representativeLicense' AS license, " +
                    "expected_target_version, decided_by_account_id FROM company_profile_change_proposal_items WHERE id=?",
                item.id,
            ),
        ).containsEntry("amount", "200")
            .containsEntry("license", "false")
            .containsEntry("expected_target_version", 2L)
            .containsEntry("decided_by_account_id", null)

        assertThat(decide(fixture, listOf(amountOnly))).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(CompanyProfileProposalConflictReason.ITEM_VERSION_CONFLICT),
        )
        val invalid = assertThrows<MateException> { decide(fixture, listOf(amountOnly.copy(expectedVersion = remaining.version))) }
        assertThat(invalid.errorCode).isEqualTo(CompanyProfileProposalErrorCode.INVALID_DECISION)
        assertThat(decide(fixture, listOf(accept(capabilityItem(fixture.proposalId)))))
            .isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)

        val accepted = readCapability(fixture, item.id)
        assertThat(accepted.status).isEqualTo(CompanyProfileProposalItemStatus.ACCEPTED)
        assertThat(accepted.currentValue).isEqualTo(remaining.afterValue)
        val history =
            jdbc.queryForList(
                "SELECT before_amount_krw,after_amount_krw,before_representative_license,after_representative_license, " +
                    "source_observation_id,valid_to FROM company_construction_capability_entry_history " +
                    "WHERE company_id=? AND resulting_version>1 ORDER BY resulting_version",
                fixture.companyId,
            )
        assertThat(history).hasSize(2)
        assertThat(history[0])
            .containsEntry("before_amount_krw", BigDecimal("100"))
            .containsEntry("after_amount_krw", BigDecimal("200"))
            .containsEntry("before_representative_license", false)
            .containsEntry("after_representative_license", false)
        assertThat(history[0]["valid_to"]).isNotNull()
        assertThat(history[1])
            .containsEntry("before_amount_krw", BigDecimal("200"))
            .containsEntry("after_amount_krw", BigDecimal("200"))
            .containsEntry("before_representative_license", false)
            .containsEntry("after_representative_license", true)
            .containsEntry("valid_to", null)
            .containsEntry("source_observation_id", history[0]["source_observation_id"])
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_provenances WHERE source_observation_id=?",
                Long::class.java,
                history[0]["source_observation_id"],
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `대표면허 미확인만 반영하고 남은 금액을 거절하면 이전 평가액을 유지한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        val licenseOnly = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.REPRESENTATIVE_LICENSE)

        assertThat(decide(fixture, listOf(licenseOnly))).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val remaining = readCapability(fixture, item.id)
        assertThat(remaining.canSelectCapabilityFields).isFalse()
        assertThat(remaining.beforeValue).isEqualTo(CompanyProfileProposalValueResult.Capability(BigDecimal("100"), null, null))
        assertThat(remaining.beforeValue).isEqualTo(remaining.currentValue)
        assertThat(
            jdbc.queryForObject(
                "SELECT jsonb_typeof(before_value->'representativeLicense') FROM company_profile_change_proposal_items WHERE id=?",
                String::class.java,
                item.id,
            ),
        ).isEqualTo("null")

        assertThat(decide(fixture, listOf(reject(capabilityItem(fixture.proposalId)))))
            .isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val rejected = readCapability(fixture, item.id)
        assertThat(rejected.status).isEqualTo(CompanyProfileProposalItemStatus.REJECTED)
        assertThat(rejected.currentValue).isEqualTo(remaining.currentValue)
        assertThat(rejected.currentTargetVersion).isEqualTo(2L)
        val current = capabilityAt(fixture)
        assertThat(current.representativeLicense).isNull()
        assertThat(current.provenanceType).isEqualTo(CompanyProfileValueSource.AUTO_INITIAL)
        assertThat(current.snapshotDate).isEqualTo(LocalDate.of(2026, 1, 1))
        assertThat(capabilityAt(fixture, databaseTime())).isEqualTo(current)
    }

    @Test
    fun `수기 평가액을 보류하면 면허만 수락한 뒤 금액을 거절해도 이전 출처와 자료 연도가 남는다`() {
        val fixture = reportProposal("N", "Y", "200", manualBeforeProposal = true)
        val item = capabilityItem(fixture.proposalId)
        val before = capabilityAt(fixture)
        val licenseOnly = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.REPRESENTATIVE_LICENSE)

        assertThat(decide(fixture, listOf(licenseOnly))).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val applied = capabilityAt(fixture)
        assertThat(applied).isEqualTo(before.copy(representativeLicense = true, version = before.version + 1))
        assertThat(applied.provenanceType).isEqualTo(CompanyProfileValueSource.ADMIN_MANUAL)
        assertThat(applied.snapshotDate).isNull()
        assertThat(CompanyProfileDataStatusPolicy.capabilityDataYear(applied.snapshotDate, applied.assessmentYear)).isEqualTo(2025)
        assertThat(capabilityAt(fixture, databaseTime())).isEqualTo(applied)
        assertThat(decide(fixture, listOf(reject(capabilityItem(fixture.proposalId)))))
            .isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(capabilityAt(fixture)).isEqualTo(applied)
    }

    @Test
    fun `회사 통합 시 수기 평가액은 옮기고 보고서에서 수락한 대표면허는 옮기지 않는다`() {
        val fixture = reportProposal("N", "Y", "200", manualBeforeProposal = true)
        assertThat(capabilityAt(transferManualCapability(fixture)).representativeLicense).isFalse()
        val item = capabilityItem(fixture.proposalId)
        val licenseOnly = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.REPRESENTATIVE_LICENSE)

        assertThat(decide(fixture, listOf(licenseOnly))).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(decide(fixture, listOf(reject(capabilityItem(fixture.proposalId)))))
            .isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)

        val target = transferManualCapability(fixture)
        val transferred = capabilityAt(target)
        assertThat(transferred.amountKrw).isEqualByComparingTo("110")
        assertThat(transferred.assessmentYear).isEqualTo(2025)
        assertThat(transferred.provenanceType).isEqualTo(CompanyProfileValueSource.ADMIN_MANUAL)
        assertThat(transferred.representativeLicense).isNull()
        assertThat(capabilityAt(fixture).representativeLicense).isTrue()

        val beforeEdit = databaseTime()
        transactionTemplate.executeWithoutResult {
            capabilityManual.update(
                UpdateCompanyCapabilityManualPersistenceCommand(
                    target.companyId,
                    target.accountId,
                    transferred.assessmentId,
                    CompanyCapabilityManualValues(BigDecimal("300"), 2025, null),
                    transferred.version,
                    databaseTime(),
                ),
            )
        }
        assertThat(capabilityAt(target).amountKrw).isEqualByComparingTo("300")
        assertThat(capabilityAt(target, beforeEdit)).isEqualTo(transferred)
        transactionTemplate.executeWithoutResult {
            capabilityManual.delete(
                DeleteCompanyCapabilityManualPersistenceCommand(
                    target.companyId,
                    target.accountId,
                    transferred.assessmentId,
                    databaseTime(),
                ),
            )
        }
        assertThat(capabilityQuery.findEntries(CompanyConstructionCapabilityReadQuery(target.companyId, null, null, 2))).isEmpty()
    }

    private fun transferManualCapability(fixture: Fixture) =
        insertCompany(nextBusinessNumber()).let { targetId ->
            transactionTemplate.executeWithoutResult {
                manualTransfer.transfer(fixture.companyId, targetId, fixture.accountId, databaseTime())
            }
            fixture.copy(companyId = targetId)
        }

    @Test
    fun `면허 다음에 평가액까지 수락한 시점부터 새 보고서의 출처와 자료 연도를 적용한다`() {
        val fixture = reportProposal("N", "Y", "200", manualBeforeProposal = true)
        val item = capabilityItem(fixture.proposalId)
        val licenseOnly = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.REPRESENTATIVE_LICENSE)
        assertThat(decide(fixture, listOf(licenseOnly))).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val afterLicense = databaseTime()
        val manual = capabilityAt(fixture)

        assertThat(decide(fixture, listOf(accept(capabilityItem(fixture.proposalId)))))
            .isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val current = capabilityAt(fixture)
        assertThat(current.provenanceType).isEqualTo(CompanyProfileValueSource.ADMIN_ACCEPTED_EXTERNAL)
        assertThat(current.snapshotDate).isEqualTo(LocalDate.of(2026, 1, 2))
        assertThat(current.amountKrw).isEqualByComparingTo("200")
        assertThat(CompanyProfileDataStatusPolicy.capabilityDataYear(current.snapshotDate, current.assessmentYear)).isEqualTo(2026)
        assertThat(capabilityAt(fixture, databaseTime())).isEqualTo(current)
        assertThat(manual.provenanceType).isEqualTo(CompanyProfileValueSource.ADMIN_MANUAL)
        assertThat(capabilityAt(fixture, afterLicense)).isEqualTo(manual)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history h " +
                    "JOIN company_profile_change_proposal_items i ON h.source_observation_id=i.source_capability_observation_id " +
                    "WHERE h.company_id=? AND i.id=? AND h.value_source='ADMIN_ACCEPTED_EXTERNAL'",
                Long::class.java,
                fixture.companyId,
                item.id,
            ),
        ).isEqualTo(2L)
    }

    private fun capabilityAt(
        fixture: Fixture,
        cutoff: OffsetDateTime? = null,
    ) = capabilityQuery
        .findEntries(CompanyConstructionCapabilityReadQuery(fixture.companyId, cutoff?.toLocalDate(), cutoff, 2))
        .single()

    @Test
    fun `같은 버전으로 각 값을 동시에 수락하면 한 값만 반영하고 나머지 요청은 버전 충돌이다`() {
        val fixture = reportProposal(initialRepresentative = "N", nextRepresentative = "Y", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val tasks =
                CompanyCapabilityProposalField.entries.map { field ->
                    Callable { decide(fixture, listOf(accept(item).copy(acceptedCapabilityField = field))) }
                }
            assertThat(pool.invokeAll(tasks).map { it.get() }).containsExactlyInAnyOrder(
                CompanyProfileProposalDecisionTransactionOutcome.Completed,
                CompanyProfileProposalDecisionTransactionOutcome.Conflict(CompanyProfileProposalConflictReason.ITEM_VERSION_CONFLICT),
            )
            val remaining = readCapability(fixture, item.id)
            assertThat(remaining.status).isEqualTo(CompanyProfileProposalItemStatus.PENDING)
            assertThat(remaining.currentTargetVersion).isEqualTo(2L)
            assertThat(remaining.currentValue).isIn(
                CompanyProfileProposalValueResult.Capability(BigDecimal("100"), true, null),
                CompanyProfileProposalValueResult.Capability(BigDecimal("200"), false, null),
            )
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `다른 회사의 이력에 이미 연결된 근거는 재사용하지 않고 부분 수락 전체를 되돌린다`() {
        val fixture = reportProposal(initialRepresentative = "N", nextRepresentative = "Y", nextAmount = "200")
        val other = reportProposal(initialRepresentative = "N", nextRepresentative = "Y", nextAmount = "300")
        val item = capabilityItem(fixture.proposalId)
        val amountOnly = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.AMOUNT_KRW)
        val forged =
            jdbc.update(
                "UPDATE company_construction_capability_provenances SET source_observation_id=" +
                    "(SELECT source_capability_observation_id FROM company_profile_change_proposal_items WHERE id=?) " +
                    "WHERE capability_entry_id=(SELECT id FROM company_construction_capability_entries WHERE company_id=?)",
                item.id,
                other.companyId,
            )
        assertThat(forged).isEqualTo(1)

        assertThrows<MateException> { decide(fixture, listOf(amountOnly)) }

        assertThat(capabilityItem(fixture.proposalId)).isEqualTo(item)
        assertThat(readCapability(fixture, item.id).currentTargetVersion).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_construction_capability_entry_history WHERE company_id=?",
                Long::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `일부 거절과 인증 항목 선택 및 선택하지 않은 원본 훼손은 일괄 결정을 막는다`() {
        val fixture = reportProposal(initialRepresentative = "N", nextRepresentative = "Y", nextAmount = "200")
        val capability = capabilityItem(fixture.proposalId)
        val certification = certificationItem(fixture.proposalId)
        val field = CompanyCapabilityProposalField.AMOUNT_KRW
        val invalid = listOf(reject(capability), accept(certification))
        invalid.forEach { request ->
            val error = assertThrows<MateException> { decide(fixture, listOf(request.copy(acceptedCapabilityField = field))) }
            assertThat(error.errorCode).isEqualTo(CompanyProfileProposalErrorCode.INVALID_DECISION)
        }
        jdbc.update(
            "UPDATE procurement_company_capability_observations SET representative_license=FALSE " +
                "WHERE id=(SELECT source_capability_observation_id FROM company_profile_change_proposal_items WHERE id=?)",
            capability.id,
        )
        assertThrows<MateException> {
            decide(fixture, listOf(accept(capability).copy(acceptedCapabilityField = field), accept(certification)))
        }
        assertThat(itemStatus(certification.id)).isEqualTo("PENDING")
        assertThat(capabilityItem(fixture.proposalId)).isEqualTo(capability)
        assertThat(readCapability(fixture, capability.id).currentTargetVersion).isEqualTo(1L)
    }

    private fun readCapability(
        fixture: Fixture,
        itemId: UUID,
    ) = CompanyProfileProposalResultMapper()
        .toResult(required(proposalQuery.findOne(fixture.companyId, fixture.proposalId)))
        .items
        .single { it.itemId == itemId }

    @Test
    fun `capability true to null ACCEPT는 year를 보존하고 nullable representative를 적용한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "", nextAmount = "100")
        val item = capabilityItem(fixture.proposalId)
        jdbc.update(
            "UPDATE company_construction_capability_entries SET assessment_year=2025 WHERE company_id=?",
            fixture.companyId,
        )
        jdbc.update(
            "UPDATE company_construction_capability_entry_history SET after_assessment_year=2025 WHERE company_id=? AND valid_to IS NULL",
            fixture.companyId,
        )

        val outcome = decide(fixture, listOf(accept(item)))

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(
            jdbc.queryForMap(
                "SELECT representative_license,assessment_year,value_source,version FROM company_construction_capability_entries WHERE company_id=?",
                fixture.companyId,
            ),
        ).containsEntry("representative_license", null)
            .containsEntry("assessment_year", 2025)
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("version", 2L)
        assertThat(
            jdbc.queryForMap(
                "SELECT after_representative_license,source_observation_id FROM company_construction_capability_entry_history WHERE company_id=? AND resulting_version=2",
                fixture.companyId,
            ),
        ).containsEntry("after_representative_license", null)
        assertThat(itemStatus(item.id)).isEqualTo("ACCEPTED")
    }

    @Test
    fun `certification ACCEPT는 current history provenance를 한 transaction에서 갱신한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "100")
        val item = certificationItem(fixture.proposalId)

        val outcome = decide(fixture, listOf(accept(item)))

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val current =
            jdbc.queryForMap(
                "SELECT id,certification_status,value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_by_account_id FROM company_public_certification_values WHERE company_id=? AND certification_type='WOMEN_OWNED'",
                fixture.companyId,
            )
        assertThat(current)
            .containsEntry("certification_status", "YES")
            .containsEntry("value_source", "ADMIN_ACCEPTED_EXTERNAL")
            .containsEntry("version", 2L)
            .containsEntry("is_active", true)
            .containsEntry("confirmed_by_account_id", fixture.accountId)
        assertThat(current["source_snapshot_id"]).isNotNull()
        assertThat(current["source_observation_id"]).isNotNull()
        assertThat(
            jdbc.queryForMap(
                "SELECT action,before_status,after_status,resulting_version,valid_to FROM company_public_certification_value_history WHERE certification_value_id=? AND resulting_version=2",
                current["id"],
            ),
        ).containsEntry("action", "UPDATE")
            .containsEntry("before_status", "NO")
            .containsEntry("after_status", "YES")
            .containsEntry("resulting_version", 2L)
            .containsEntry("valid_to", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_public_certification_provenances WHERE certification_value_id=? AND source_observation_id=?",
                Long::class.java,
                current["id"],
                current["source_observation_id"],
            ),
        ).isEqualTo(1L)
        assertThat(itemStatus(item.id)).isEqualTo("ACCEPTED")
    }

    @Test
    fun `DB보다 과거인 Clock에서도 capability와 certification batch 결정시각은 DB floor 이상으로 같다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "200")
        val items = proposalItems(fixture.proposalId)
        val capability = items.first { it.fieldType == "CAPABILITY_AMOUNT" }
        val certification = items.first { it.fieldType == "PUBLIC_CERTIFICATION" }
        val databaseFloor = databaseTime()
        val lifecycleFloor = proposalLifecycleFloor(fixture.proposalId)

        val outcome = decide(fixture, listOf(accept(capability), accept(certification)))

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val decisionTimes = reportDecisionTimes(fixture)
        assertThat(databaseFloor.toInstant()).isAfter(Instant.EPOCH)
        assertThat(decisionTimes).allMatch { !it.isBefore(databaseFloor) }
        assertThat(decisionTimes).allMatch { !it.isBefore(lifecycleFloor) }
        assertThat(decisionTimes.distinct()).hasSize(1)
    }

    @Test
    fun `수기 변경 후에는 선택이 비활성화되고 이미 전송한 수락은 대상 버전 충돌로 거절한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "N", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        assertThat(readCapability(fixture, item.id).canSelectCapabilityFields).isTrue()
        val entryId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM company_construction_capability_entries WHERE company_id=?",
                    UUID::class.java,
                    fixture.companyId,
                ),
            )
        transactionTemplate.executeWithoutResult {
            capabilityManual.update(
                UpdateCompanyCapabilityManualPersistenceCommand(
                    fixture.companyId,
                    fixture.accountId,
                    entryId,
                    CompanyCapabilityManualValues(BigDecimal("300"), 2025, true),
                    1L,
                    capabilityEntryCreatedAt(entryId).plusHours(1),
                ),
            )
        }

        assertThat(readCapability(fixture, item.id).canSelectCapabilityFields).isFalse()
        val partial = accept(item).copy(acceptedCapabilityField = CompanyCapabilityProposalField.REPRESENTATIVE_LICENSE)
        assertThat(decide(fixture, listOf(partial))).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(CompanyProfileProposalConflictReason.TARGET_STALE),
        )
        val outcome = decide(fixture, listOf(accept(item)))

        assertThat(outcome).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(CompanyProfileProposalConflictReason.TARGET_STALE),
        )
        assertThat(
            jdbc.queryForObject(
                "SELECT amount_krw FROM company_construction_capability_entries WHERE id=?",
                BigDecimal::class.java,
                entryId,
            ),
        ).isEqualByComparingTo("300")
        assertThat(itemStatus(item.id)).isEqualTo("PENDING")
    }

    @Test
    fun `REJECT는 target version이 바뀌어도 제안 item version만 일치하면 결정한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        val entryId =
            required(
                jdbc.queryForObject(
                    "SELECT id FROM company_construction_capability_entries WHERE company_id=?",
                    UUID::class.java,
                    fixture.companyId,
                ),
            )
        transactionTemplate.executeWithoutResult {
            capabilityManual.update(
                UpdateCompanyCapabilityManualPersistenceCommand(
                    fixture.companyId,
                    fixture.accountId,
                    entryId,
                    CompanyCapabilityManualValues(BigDecimal("300"), 2025, true),
                    1L,
                    capabilityEntryCreatedAt(entryId).plusHours(1),
                ),
            )
        }

        val outcome = decide(fixture, listOf(reject(item)))

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(itemStatus(item.id)).isEqualTo("REJECTED")
        assertThat(
            jdbc.queryForObject(
                "SELECT amount_krw FROM company_construction_capability_entries WHERE id=?",
                BigDecimal::class.java,
                entryId,
            ),
        ).isEqualByComparingTo("300")
    }

    @Test
    fun `동시 REJECT는 first writer 한 건만 성공하고 최신 terminal reason을 반환한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val tasks =
                listOf(
                    Callable { decide(fixture, listOf(reject(item))) },
                    Callable { decide(fixture, listOf(reject(item))) },
                )
            val outcomes = pool.invokeAll(tasks).map { it.get() }

            assertThat(outcomes).containsExactlyInAnyOrder(
                CompanyProfileProposalDecisionTransactionOutcome.Completed,
                CompanyProfileProposalDecisionTransactionOutcome.Conflict(
                    CompanyProfileProposalConflictReason.ITEM_ALREADY_DECIDED,
                ),
            )
            assertThat(itemStatus(item.id)).isEqualTo("REJECTED")
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `번호 정정으로 무효화된 항목은 별도 충돌 사유로 결정을 막는다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "200")
        val item = capabilityItem(fixture.proposalId)
        val invalidatedAt =
            required(
                jdbc.queryForObject(
                    "SELECT GREATEST(created_at,updated_at,clock_timestamp()) " +
                        "FROM company_profile_change_proposal_items WHERE id=?",
                    OffsetDateTime::class.java,
                    item.id,
                ),
            )
        jdbc.update(
            "UPDATE company_profile_change_proposal_items " +
                "SET status='INVALIDATED',invalidation_reason='BUSINESS_NUMBER_CORRECTED',invalidated_at=?,updated_at=? WHERE id=?",
            invalidatedAt,
            invalidatedAt,
            item.id,
        )

        val outcome = decide(fixture, listOf(accept(item)))

        assertThat(outcome).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(CompanyProfileProposalConflictReason.ITEM_INVALIDATED),
        )
        assertThat(itemStatus(item.id)).isEqualTo("INVALIDATED")
    }

    @Test
    fun `source snapshot mismatch 한 건은 mixed batch 전체를 rollback한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "N", nextAmount = "200")
        val items = proposalItems(fixture.proposalId)
        val capability = items.first { it.fieldType == "CAPABILITY_AMOUNT" }
        val certification = items.first { it.fieldType == "PUBLIC_CERTIFICATION" }
        val other = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "999")
        val foreignObservation =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT source_capability_observation_id FROM company_profile_change_proposal_items WHERE proposal_id=? AND field_type='CAPABILITY_AMOUNT'",
                    Long::class.java,
                    other.proposalId,
                ),
            )
        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET source_capability_observation_id=? WHERE id=?",
            foreignObservation,
            capability.id,
        )

        assertThrows<MateException> {
            decide(fixture, listOf(accept(capability), reject(certification)))
        }

        assertThat(itemStatus(capability.id)).isEqualTo("PENDING")
        assertThat(itemStatus(certification.id)).isEqualTo("PENDING")
        assertThat(
            jdbc.queryForObject(
                "SELECT amount_krw FROM company_construction_capability_entries WHERE company_id=?",
                BigDecimal::class.java,
                fixture.companyId,
            ),
        ).isEqualByComparingTo("100")
    }

    @Test
    fun `certification source observation이 다른 snapshot 소속이면 ACCEPT 전에 거부한다`() {
        val fixture = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "100")
        val item = certificationItem(fixture.proposalId)
        val other = reportProposal(initialRepresentative = "Y", nextRepresentative = "Y", nextAmount = "100")
        val foreignObservation =
            required(
                jdbc.queryForObject(
                    "SELECT source_certification_observation_id FROM company_profile_change_proposal_items WHERE proposal_id=? AND field_type='PUBLIC_CERTIFICATION'",
                    Long::class.java,
                    other.proposalId,
                ),
            )
        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET source_certification_observation_id=? WHERE id=?",
            foreignObservation,
            item.id,
        )

        assertThrows<MateException> { decide(fixture, listOf(accept(item))) }

        assertThat(itemStatus(item.id)).isEqualTo("PENDING")
        assertThat(
            jdbc.queryForObject(
                "SELECT certification_status FROM company_public_certification_values WHERE company_id=? AND certification_type='WOMEN_OWNED'",
                String::class.java,
                fixture.companyId,
            ),
        ).isEqualTo("NO")
    }

    private fun reportProposal(
        initialRepresentative: String,
        nextRepresentative: String,
        nextAmount: String,
        manualBeforeProposal: Boolean = false,
    ): Fixture {
        val accountId = insertAccount()
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val initial = ingest(businessNumber, LocalDate.of(2026, 1, 1), "100", initialRepresentative, "N")
        assertThat(projectionUseCase.project(ProjectCompanyProfileFromReportCommand(initial, companyId)).outcome)
            .isEqualTo(CompanyProfileReportProjectionOutcome.PROJECTED)
        if (manualBeforeProposal) {
            val entry = capabilityQuery.findEntries(CompanyConstructionCapabilityReadQuery(companyId, null, null, 2)).single()
            transactionTemplate.executeWithoutResult {
                capabilityManual.update(
                    UpdateCompanyCapabilityManualPersistenceCommand(
                        companyId,
                        accountId,
                        entry.assessmentId,
                        CompanyCapabilityManualValues(BigDecimal("110"), 2025, entry.representativeLicense),
                        entry.version,
                        databaseTime(),
                    ),
                )
            }
        }
        val next = ingest(businessNumber, LocalDate.of(2026, 1, 2), nextAmount, nextRepresentative, "Y")
        assertThat(projectionUseCase.project(ProjectCompanyProfileFromReportCommand(next, companyId)).outcome)
            .isEqualTo(CompanyProfileReportProjectionOutcome.PROJECTED)
        val proposalId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM company_profile_change_proposals WHERE company_id=? AND source_snapshot_id=?",
                    UUID::class.java,
                    companyId,
                    next,
                ),
            )
        return Fixture(accountId, companyId, proposalId)
    }

    private fun ingest(
        businessNumber: String,
        date: LocalDate,
        amount: String,
        representative: String,
        women: String,
    ): UUID {
        val row = "회사\t$businessNumber\t일반\t토공사업\t$representative\t$women\tN\tN\t$amount"
        return ingestUseCase
            .ingest(
                IngestProcurementCompanyReportCommand(
                    UUID.randomUUID(),
                    "proposal-${UUID.randomUUID()}",
                    date,
                    SyntheticProcurementCompanyReportFixture.source("$HEADER\n$row\n"),
                ),
            ).snapshotId
    }

    private fun decide(
        fixture: Fixture,
        items: List<CompanyProfileProposalItemDecisionCommand>,
    ): CompanyProfileProposalDecisionTransactionOutcome =
        required(
            transactionTemplate.execute {
                fixedPastDecisionTransaction().decide(fixture.accountId, fixture.companyId, fixture.proposalId, items)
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

    private fun proposalItems(proposalId: UUID): List<Item> =
        jdbc.query(
            "SELECT id,field_type,version FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY field_type,target_key,id",
            { result, _ -> Item(UUID.fromString(result.getString("id")), result.getString("field_type"), result.getLong("version")) },
            proposalId,
        )

    private fun capabilityItem(proposalId: UUID): Item = proposalItems(proposalId).first { it.fieldType == "CAPABILITY_AMOUNT" }

    private fun certificationItem(proposalId: UUID): Item = proposalItems(proposalId).first { it.fieldType == "PUBLIC_CERTIFICATION" }

    private fun accept(item: Item) = CompanyProfileProposalItemDecisionCommand(item.id, CompanyProfileProposalDecision.ACCEPT, item.version)

    private fun reject(item: Item) = CompanyProfileProposalItemDecisionCommand(item.id, CompanyProfileProposalDecision.REJECT, item.version)

    private fun itemStatus(id: UUID): String =
        required(jdbc.queryForObject("SELECT status FROM company_profile_change_proposal_items WHERE id=?", String::class.java, id))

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

    private fun reportDecisionTimes(fixture: Fixture): List<OffsetDateTime> =
        listOf(
            decisionTime(
                "SELECT confirmed_at FROM company_construction_capability_entries WHERE company_id=?",
                fixture.companyId,
            ),
            decisionTime(
                "SELECT valid_from FROM company_construction_capability_entry_history " +
                    "WHERE company_id=? AND resulting_version=2",
                fixture.companyId,
            ),
            decisionTime(
                "SELECT confirmed_at FROM company_public_certification_values " +
                    "WHERE company_id=? AND certification_type='WOMEN_OWNED'",
                fixture.companyId,
            ),
            decisionTime(
                "SELECT valid_from FROM company_public_certification_value_history " +
                    "WHERE company_id=? AND certification_type='WOMEN_OWNED' AND resulting_version=2",
                fixture.companyId,
            ),
            decisionTime(
                "SELECT updated_at FROM company_profile_change_proposals WHERE id=?",
                fixture.proposalId,
            ),
        ) +
            jdbc.queryForList(
                "SELECT decided_at FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY id",
                OffsetDateTime::class.java,
                fixture.proposalId,
            )

    private fun decisionTime(
        sql: String,
        argument: Any,
    ): OffsetDateTime = required(jdbc.queryForObject(sql, OffsetDateTime::class.java, argument))

    private fun capabilityEntryCreatedAt(entryId: UUID): OffsetDateTime =
        required(
            jdbc.queryForObject(
                "SELECT created_at FROM company_construction_capability_entries WHERE id=?",
                OffsetDateTime::class.java,
                entryId,
            ),
        )

    private fun insertAccount(): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "proposal-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(businessNumber: String): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','proposal-company',?,'representative','LEGACY') RETURNING id",
                Long::class.java,
                businessNumber,
            ),
        )

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private fun nextBusinessNumber(): String {
        val prefix = (businessSequence++ % 1_000_000_000).toString().padStart(9, '0')
        val weights = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)
        var sum = prefix.indices.sumOf { (prefix[it] - '0') * weights[it] }
        sum += ((prefix[8] - '0') * 5) / 10
        return prefix + ((10 - sum % 10) % 10)
    }

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val proposalId: UUID,
    )

    private data class Item(
        val id: UUID,
        val fieldType: String,
        val version: Long,
    )

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
        var businessSequence = 930_000_000
    }
}
