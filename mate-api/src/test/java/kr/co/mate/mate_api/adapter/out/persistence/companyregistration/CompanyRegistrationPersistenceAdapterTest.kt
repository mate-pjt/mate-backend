package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSourceQueryPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentDeletionPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.DeleteCompanyDocumentPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.RespondToCompanyMergeProposalPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.service.companymerge.CompanyMergeReviewService
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileEnrichmentStepCommitResult
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompanyProfileEnrichmentStepExecution
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.CompleteCompanyProfileEnrichmentStepService
import kr.co.mate.mate_api.application.service.companyprofile.enrichment.PublicProcurementPerformancePeriodTransactionService
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualCapability
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPosition
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationRequestDigestPolicy
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.math.BigInteger
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyRegistrationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: CompanyRegistrationPersistencePort

    @Autowired
    private lateinit var unverifiedPort: UnverifiedCompanyRegistrationPersistencePort

    @Autowired
    private lateinit var getProposal: GetCompanyRegistrationProposalUseCase

    @Autowired
    private lateinit var proposalQueryPort: CompanyRegistrationProposalQueryPort

    @Autowired
    private lateinit var bidNoticeFilterSourceQueryPort: CurrentCompanyBidNoticeFilterSourceQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var createAdminRefreshRun: CreateCompanyProfileAdminRefreshRunUseCase

    @Autowired
    private lateinit var completeEnrichmentStep: CompleteCompanyProfileEnrichmentStepService

    @Autowired
    private lateinit var performancePeriodTransactionService: PublicProcurementPerformancePeriodTransactionService

    @Autowired private lateinit var mergeCommands: CompanyMergeCommandPersistencePort

    @Autowired private lateinit var mergeQueries: CompanyMergeQueryPort

    @Autowired private lateinit var mergeProposals: CompanyMergeProposalPersistencePort

    @Autowired private lateinit var deletionPort: CompanyDocumentDeletionPersistencePort

    @Autowired private lateinit var proposalUseCase: GetCompanyRegistrationProposalUseCase

    @Autowired private lateinit var verifiedUseCase: RegisterVerifiedCompanyUseCase

    private val digester = CompanyOnboardingRequestDigester()

    @BeforeEach
    fun setUp() {
        cleanFixtures()
    }

    @AfterEach
    fun tearDown() {
        cleanFixtures()
    }

    @Test
    fun `완료된 signup run과 company ADMIN 문서 identity 주력업종 request를 같은 DB 시각으로 확정한다`() {
        val fixture = insertAcceptedProposal("success@example.com")

        val outcome = port.register(command(fixture))

        assertThat(outcome).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        val registered = outcome as CompanyRegistrationPersistenceOutcome.Registered
        assertThat(registered.replayed).isFalse()
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT c.type = 'CLIENT'
                       AND c.company_name = '(주)테스트건설'
                       AND c.business_number = '1234567891'
                       AND c.representative_name = '테스트대표'
                       AND c.opening_date = DATE '2020-01-01'
                       AND c.verification_status = 'VERIFIED'
                       AND c.region_id = ?
                       AND c.preferred_bid_notice_amount_range IS NULL
                       AND m.status = 'ACTIVE'
                       AND p.type = 'REPRESENTATIVE'
                       AND p.name = '대표자'
                       AND (SELECT COUNT(*) FROM company_membership_permissions mp WHERE mp.membership_id = m.id) = 15
                       AND d.company_id = c.id
                       AND v.status = 'VERIFIED'
                       AND bi.status = 'VERIFIED'
                       AND ci.is_primary = TRUE
                       AND rr.primary_industry_source = 'NARA_ECHO'
                       AND c.created_at = c.updated_at
                       AND c.created_at = m.created_at
                       AND c.created_at = m.updated_at
                       AND c.created_at = m.joined_at
                       AND c.created_at = ci.created_at
                       AND c.created_at = ci.updated_at
                       AND c.created_at = d.updated_at
                       AND c.created_at = v.updated_at
                       AND c.created_at = bi.verified_at
                       AND c.created_at = rr.created_at
                       AND rr.created_at = rr.completed_at
                FROM companies c
                JOIN company_memberships m ON m.company_id = c.id
                JOIN company_positions p ON p.id = m.position_id AND p.company_id = c.id
                JOIN company_documents d ON d.id = ?
                JOIN company_document_versions v ON v.id = ?
                JOIN business_identities bi ON bi.business_number = c.business_number
                JOIN company_industries ci ON ci.company_id = c.id AND ci.deleted_at IS NULL
                JOIN company_registration_requests rr ON rr.company_id = c.id
                """.trimIndent(),
                Boolean::class.java,
                regionId("11680"),
                fixture.documentId,
                fixture.versionId,
            ),
        ).isTrue()
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_positions")).isEqualTo(1)
        assertThat(count("company_membership_permissions")).isEqualTo(15)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `proposal 기본정보는 증명서 OCR을 사용하고 나라장터 회사명 주소는 비교 snapshot으로만 분리한다`() {
        val fixture = insertAcceptedProposal("proposal-source@example.com", withConnection = false)
        jdbcTemplate.update(
            """
            UPDATE business_registration_verification_results
            SET proposed_company_name='다른 공개 회사',
                proposed_base_address='대전광역시 공개구',
                proposed_detail_address='공개동 1'
            WHERE id=?
            """.trimIndent(),
            fixture.proposalId,
        )

        val snapshot =
            requireNotNull(
                proposalQueryPort.findOwned(
                    FindOwnedCompanyRegistrationProposalQuery(fixture.accountId, fixture.proposalId),
                ),
            )

        assertThat(snapshot.state).isEqualTo(CompanyRegistrationProposalReadState.CURRENT)
        assertThat(snapshot.profile.companyName).isEqualTo("(주)테스트건설")
        assertThat(snapshot.profile.baseAddress).isEqualTo("서울특별시 강남구")
        assertThat(snapshot.profile.detailAddress).isNull()
        assertThat(snapshot.profile.telephoneNumber).isEqualTo("02-0000-0000")
        assertThat(snapshot.publicInformation?.companyName).isEqualTo("다른 공개 회사")
        assertThat(snapshot.publicInformation?.businessAddress).isEqualTo("대전광역시 공개구 공개동 1")
    }

    @Test
    fun `나라장터 미등록이어도 proposal과 등록은 증명서 회사명 주소를 유지한다`() {
        val fixture = insertAcceptedProposal("not-registered-source@example.com", withConnection = false)
        jdbcTemplate.update(
            """
            UPDATE business_registration_verification_results
            SET nara_lookup_status='NOT_REGISTERED',
                proposed_company_name=NULL,
                proposed_representative_name=NULL,
                proposed_phone_number=NULL,
                proposed_base_address=NULL,
                proposed_detail_address=NULL,
                primary_industry_id=NULL,
                primary_nara_industry_code=NULL,
                primary_source_industry_name=NULL,
                primary_resolved_industry_name=NULL,
                proposal_source='USER_REQUIRED'
            WHERE id=?
            """.trimIndent(),
            fixture.proposalId,
        )

        val snapshot =
            requireNotNull(
                proposalQueryPort.findOwned(
                    FindOwnedCompanyRegistrationProposalQuery(fixture.accountId, fixture.proposalId),
                ),
            )
        val registered = port.register(command(fixture)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(snapshot.state).isEqualTo(CompanyRegistrationProposalReadState.CURRENT)
        assertThat(snapshot.profile.companyName).isEqualTo("(주)테스트건설")
        assertThat(snapshot.profile.baseAddress).isEqualTo("서울특별시 강남구")
        assertThat(snapshot.profile.telephoneNumber).isNull()
        assertThat(snapshot.publicInformation).isNull()
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT company_name, base_address, detail_address FROM companies WHERE id=?",
                registered.companyId,
            ),
        ).containsEntry("company_name", "(주)테스트건설")
            .containsEntry("base_address", "서울특별시 강남구")
            .containsEntry("detail_address", null)
    }

    @Test
    fun `rollout 이전 OCR에 증명서 회사명 주소가 없으면 proposal은 stale이고 등록은 NOT_READY다`() {
        val fixture = insertAcceptedProposal("legacy-ocr-profile@example.com", withConnection = false)
        jdbcTemplate.update(
            """
            UPDATE business_registration_ocr_results
            SET company_name_raw=NULL,
                company_name_normalized=NULL,
                company_name_confidence=NULL,
                company_name_provenance=NULL,
                business_address_raw=NULL,
                business_address_normalized=NULL,
                business_address_confidence=NULL,
                business_address_provenance=NULL
            WHERE version_id=?
            """.trimIndent(),
            fixture.versionId,
        )

        val snapshot =
            requireNotNull(
                proposalQueryPort.findOwned(
                    FindOwnedCompanyRegistrationProposalQuery(fixture.accountId, fixture.proposalId),
                ),
            )

        assertThat(snapshot.state).isEqualTo(CompanyRegistrationProposalReadState.STALE)
        assertThat(port.register(command(fixture))).isEqualTo(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        assertThat(count("companies")).isZero()
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `서류만으로 등록할 때도 주력 변경과 추가 업종을 함께 저장한다`() {
        val fixture = insertAcceptedProposal("selected@example.invalid", withConnection = false)
        val secondary = insertIndustry("1440", "토공사업")
        val command =
            command(fixture, primaryIndustryCode = "1440").copy(
                industries = CompanyRegistrationIndustries.of("1440", listOf("4991", "1440")),
                manualCapabilityIndustryId = fixture.primaryIndustryId,
            )
        val registered = port.register(command) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(selectedRepresentativeIndustryId(registered.companyId)).isEqualTo(secondary)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT industry_id FROM company_industries WHERE company_id=? AND deleted_at IS NULL ORDER BY is_primary DESC",
                Long::class.java,
                registered.companyId,
            ),
        ).containsExactly(secondary, fixture.primaryIndustryId)
    }

    @Test
    fun `증명서 업로드 가입은 별도 회사정보 보강 작업 없이 확인된 정보로 회사를 만든다`() {
        val fixture = insertAcceptedProposal("document-only@example.com", withConnection = false)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        val registered = outcome as CompanyRegistrationPersistenceOutcome.Registered
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) = 1
                FROM company_industries
                WHERE company_id = ?
                  AND industry_id = ?
                  AND is_primary = TRUE
                  AND value_source = 'USER_CONFIRMED'
                  AND deleted_at IS NULL
                """.trimIndent(),
                Boolean::class.java,
                registered.companyId,
                fixture.primaryIndustryId,
            ),
        ).isTrue()
        assertThat(count("account_business_connections")).isZero()
        assertThat(versionStatus(fixture.versionId)).isEqualTo("VERIFIED")
    }

    @Test
    fun `증명서 등록에 대표 면허만 답하면 평가액을 만들지 않고 회사에 보유 여부를 기록한다`() {
        val fixture = insertAcceptedProposal("license@example.com")
        val manual = CompanyRegistrationManualProfile(null, emptyMap(), representativeLicense = true)
        val result = verifiedUseCase.register(verifiedUseCaseCommand(fixture, manual))

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT registration_representative_license FROM companies WHERE id = ?",
                Boolean::class.java,
                result.companyId,
            ),
        ).isTrue()
        assertThat(count("company_construction_capability_entries")).isZero()
    }

    @Test
    fun `증명서 등록에 함께 온 수기 실적과 인증은 새 회사와 같은 transaction에서 저장된다`() {
        val fixture = insertAcceptedProposal("manual-profile@example.com")

        val result = verifiedUseCase.register(verifiedUseCaseCommand(fixture, verifiedManualProfile(fixture, BigDecimal("2000000000"))))

        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT amount_krw = 2000000000 AND display_industry_id = ? AND value_source = 'ADMIN_MANUAL'
                       AND representative_license IS NULL AND assessment_year IS NULL
                FROM company_construction_capability_entries WHERE company_id = ?
                """.trimIndent(),
                Boolean::class.java,
                fixture.primaryIndustryId,
                result.companyId,
            ),
        ).isTrue()
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT certification_status FROM company_public_certification_values
                WHERE company_id = ? AND certification_type = 'WOMEN_OWNED' AND value_source = 'ADMIN_MANUAL'
                """.trimIndent(),
                String::class.java,
                result.companyId,
            ),
        ).isEqualTo("YES")
        assertThat(count("company_public_certification_values")).isEqualTo(1)
    }

    @Test
    fun `증명서 등록의 수기 업종이 없으면 회사 문서 등록 결과를 모두 되돌린다`() {
        val fixture = insertAcceptedProposal("manual-profile-missing-industry@example.com")
        val missingIndustry = fixture.copy(primaryIndustryId = Long.MAX_VALUE)

        assertThatThrownBy {
            verifiedUseCase.register(verifiedUseCaseCommand(fixture, verifiedManualProfile(missingIndustry, BigDecimal.ONE)))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyProfileManualErrorCode.INDUSTRY_NOT_FOUND)
        }

        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(count("company_construction_capability_entries")).isZero()
        assertThat(versionStatus(fixture.versionId)).isNotEqualTo("VERIFIED")
    }

    @Test
    fun `대표자가 아니면 system 대표자와 선택한 custom 직급을 만들고 최초 full permission ADMIN을 배정한다`() {
        val fixture = insertAcceptedProposal("custom-position@example.com")

        val registered =
            port.register(
                command(fixture, representative = false, positionName = "팀장"),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.representative).isFalse()
        assertThat(registered.positionName).isEqualTo("팀장")
        assertThat(count("company_positions")).isEqualTo(2)
        assertThat(count("company_membership_permissions")).isEqualTo(15)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT type = 'CUSTOM' FROM company_positions WHERE id = ?",
                Boolean::class.java,
                registered.positionId,
            ),
        ).isTrue()
    }

    @Test
    fun `등록 선호는 회사와 최초 ADMIN을 만드는 transaction에서 함께 저장한다`() {
        val fixture = insertAcceptedProposal("preference@example.com")

        val registered =
            port.register(
                command(
                    fixture,
                    preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION,
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT preferred_bid_notice_amount_range FROM companies WHERE id = ?",
                String::class.java,
                registered.companyId,
            ),
        ).isEqualTo("FROM_100_MILLION_TO_500_MILLION")
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM company_memberships membership
                WHERE membership.company_id = ?
                  AND membership.status = 'ACTIVE'
                  AND (
                      SELECT COUNT(*)
                      FROM company_membership_permissions permission
                      WHERE permission.membership_id = membership.id
                  ) = 15
                """.trimIndent(),
                Long::class.java,
                registered.companyId,
            ),
        ).isOne()
    }

    @Test
    fun `같은 key와 canonical payload는 membership과 proposal stale 검사 전에 원 결과를 replay한다`() {
        val fixture = insertAcceptedProposal("replay@example.com")
        val key = UUID.randomUUID()
        val first = port.register(command(fixture, idempotencyKey = key)) as CompanyRegistrationPersistenceOutcome.Registered

        val replay = port.register(command(fixture, idempotencyKey = key))

        assertThat(replay).isEqualTo(first.copy(replayed = true))
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `rollout 이전 v3 digest 성공 row도 제거된 회사 profile echo 없이 원 결과를 replay한다`() {
        val fixture = insertAcceptedProposal("legacy-digest-replay@example.com")
        val key = UUID.randomUUID()
        val request = command(fixture, idempotencyKey = key)
        val first = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered
        val legacyDigest =
            CompanyRegistrationRequestDigestPolicy()
                .legacyDigest(
                    proposalId = request.proposalId,
                    proposalRevision = request.proposalRevision,
                    documentId = request.documentId,
                    versionId = request.versionId,
                    confirmedProfile =
                        CompanyRegistrationConfirmedProfile(
                            "(주)테스트건설",
                            "서울특별시 강남구",
                            null,
                            request.telephoneNumber,
                        ),
                    primaryIndustryCode = request.requestedPrimaryIndustryCode,
                    preferredBidNoticeAmountRange = request.preferredBidNoticeAmountRange,
                    positionSelection = request.positionSelection as CompanyRegistrationPositionSelection,
                    conflictChoice = request.conflictChoice,
                )
        jdbcTemplate.update(
            "UPDATE company_registration_requests SET request_digest=? WHERE account_id=? AND idempotency_key=?",
            legacyDigest.value,
            fixture.accountId,
            key,
        )

        val replay = port.register(request)

        assertThat(replay).isEqualTo(first.copy(replayed = true))
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `과거 등록 결과에 번호 정정 선택을 더한 재요청은 같은 요청으로 보지 않는다`() {
        val fixture = insertAcceptedProposal("correction-digest-conflict@example.com")
        val key = UUID.randomUUID()
        val original = command(fixture, idempotencyKey = key)
        port.register(original)
        val legacyDigest =
            CompanyRegistrationRequestDigestPolicy()
                .legacyDigest(
                    proposalId = original.proposalId,
                    proposalRevision = original.proposalRevision,
                    documentId = original.documentId,
                    versionId = original.versionId,
                    confirmedProfile =
                        CompanyRegistrationConfirmedProfile(
                            "(주)테스트건설",
                            "서울특별시 강남구",
                            null,
                            original.telephoneNumber,
                        ),
                    primaryIndustryCode = original.requestedPrimaryIndustryCode,
                    preferredBidNoticeAmountRange = original.preferredBidNoticeAmountRange,
                    positionSelection = original.positionSelection as CompanyRegistrationPositionSelection,
                    conflictChoice = original.conflictChoice,
                )
        jdbcTemplate.update(
            "UPDATE company_registration_requests SET request_digest=? WHERE account_id=? AND idempotency_key=?",
            legacyDigest.value,
            fixture.accountId,
            key,
        )

        val result =
            port.register(
                command(
                    fixture,
                    idempotencyKey = key,
                    correctionChoice =
                        CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(result).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
    }

    @Test
    fun `과거 등록 결과에 수기 값을 더한 재요청은 같은 요청으로 보지 않는다`() {
        val fixture = insertAcceptedProposal("manual-legacy-digest-conflict@example.com")
        val key = UUID.randomUUID()
        val original = command(fixture, idempotencyKey = key)
        port.register(original)
        val legacyDigest =
            CompanyRegistrationRequestDigestPolicy().legacyDigest(
                proposalId = original.proposalId,
                proposalRevision = original.proposalRevision,
                documentId = original.documentId,
                versionId = original.versionId,
                confirmedProfile = CompanyRegistrationConfirmedProfile("(주)테스트건설", "서울특별시 강남구", null, original.telephoneNumber),
                primaryIndustryCode = original.requestedPrimaryIndustryCode,
                preferredBidNoticeAmountRange = original.preferredBidNoticeAmountRange,
                positionSelection = original.positionSelection as CompanyRegistrationPositionSelection,
                conflictChoice = original.conflictChoice,
            )
        jdbcTemplate.update(
            "UPDATE company_registration_requests SET request_digest=? WHERE account_id=? AND idempotency_key=?",
            legacyDigest.value,
            fixture.accountId,
            key,
        )

        val result = port.register(original.copy(manualProfileIncluded = true))

        assertThat(result).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
    }

    @Test
    fun `같은 key와 같은 선호의 v2 요청은 원 결과를 replay한다`() {
        val fixture = insertAcceptedProposal("preference-replay@example.com")
        val key = UUID.randomUUID()
        val command =
            command(
                fixture,
                idempotencyKey = key,
                preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.ANY,
            )

        val first = port.register(command) as CompanyRegistrationPersistenceOutcome.Registered
        val replay = port.register(command)

        assertThat(replay).isEqualTo(first.copy(replayed = true))
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `같은 key의 다른 정규화 payload는 기존 membership보다 idempotency 충돌을 우선한다`() {
        val fixture = insertAcceptedProposal("idempotency@example.com")
        val key = UUID.randomUUID()
        port.register(command(fixture, idempotencyKey = key))

        val different = command(fixture, idempotencyKey = key, telephoneNumber = "02-9999-9999")

        assertThat(port.register(different)).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `같은 key에서 선호값이 달라지면 기존 등록 결과를 replay하지 않는다`() {
        val fixture = insertAcceptedProposal("preference-idempotency@example.com")
        val key = UUID.randomUUID()
        port.register(command(fixture, idempotencyKey = key, preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.ANY))

        val different =
            command(
                fixture,
                idempotencyKey = key,
                preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION,
            )

        assertThat(port.register(different)).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `같은 key에서 대표자 선택이 달라지면 기존 등록 결과를 replay하지 않는다`() {
        val fixture = insertAcceptedProposal("position-idempotency@example.com")
        val key = UUID.randomUUID()
        port.register(command(fixture, idempotencyKey = key))

        val different =
            command(
                fixture,
                idempotencyKey = key,
                representative = false,
                positionName = "사원",
            )

        assertThat(port.register(different)).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `유효한 Nara primary는 같은 code만 허용하고 master 무효화 뒤에는 다른 active code를 허용한다`() {
        val mismatchFixture = insertAcceptedProposal("industry-mismatch@example.com")
        val fallbackIndustryId = insertIndustry("1440", "토목공사업")

        assertThat(port.register(command(mismatchFixture, primaryIndustryCode = "1440")))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch)
        assertThat(count("companies")).isZero()

        jdbcTemplate.update("UPDATE industries SET is_active = false WHERE id = ?", mismatchFixture.primaryIndustryId)
        val inactive = command(mismatchFixture).copy(industries = CompanyRegistrationIndustries.of("4991", listOf("4991", "1440")))
        assertThat(port.register(inactive)).isEqualTo(CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive)
        assertThat(count("companies")).isZero()
        val fallback = port.register(command(mismatchFixture, primaryIndustryCode = "1440"))

        assertThat(fallback).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT selected_primary_industry_id FROM company_registration_requests",
                Long::class.java,
            ),
        ).isEqualTo(fallbackIndustryId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT primary_industry_source FROM company_registration_requests",
                String::class.java,
            ),
        ).isEqualTo("USER_SELECTED")
    }

    @Test
    fun `uploader 동일 번호는 CLAIMED 다른 Account 동일 번호는 CLEARED하고 context와 job을 종료한다`() {
        val fixture = insertAcceptedProposal("claim@example.com", withConnection = false)
        val otherAccountId = insertAccount("other@example.com")
        val unrelatedAccountId = insertAccount("unrelated@example.com")
        val uploaderConnection =
            insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId, withLegacyJob = true)
        val otherConnection =
            insertConnection(otherAccountId, BUSINESS_NUMBER, fixture.primaryIndustryId, withLegacyJob = true)
        val unrelatedConnection =
            insertConnection(unrelatedAccountId, OTHER_BUSINESS_NUMBER, fixture.primaryIndustryId, withLegacyJob = true)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        assertThat(connectionStatus(uploaderConnection.connectionId)).isEqualTo("CLAIMED")
        assertThat(connectionStatus(otherConnection.connectionId)).isEqualTo("CLEARED")
        assertThat(connectionStatus(unrelatedConnection.connectionId)).isEqualTo("ACTIVE")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT clear_reason FROM account_business_connections WHERE id = ?",
                String::class.java,
                otherConnection.connectionId,
            ),
        ).isEqualTo("COMPANY_VERIFIED_BY_OTHER_ACCOUNT")
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT connection_id FROM account_business_connection_filter_contexts",
                UUID::class.java,
            ),
        ).isEqualTo(unrelatedConnection.connectionId)
        assertThat(jobStatus(requireNotNull(uploaderConnection.jobId))).isEqualTo("CANCELLED")
        assertThat(jobStatus(requireNotNull(otherConnection.jobId))).isEqualTo("CANCELLED")
        assertThat(jobStatus(requireNotNull(unrelatedConnection.jobId))).isEqualTo("PENDING")
        assertThat(count("account_business_connection_requests")).isEqualTo(3)
        assertThat(count("accounts")).isEqualTo(3)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM business_identities WHERE business_number = ?",
                String::class.java,
                OTHER_BUSINESS_NUMBER,
            ),
        ).isEqualTo("UNVERIFIED")
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT c.created_at = bi.verified_at
                       AND c.created_at = claimed.claimed_at
                       AND c.created_at = cleared.cleared_at
                       AND c.created_at = claimed_job.completed_at
                       AND c.created_at = cleared_job.completed_at
                       AND c.created_at = d.updated_at
                       AND c.created_at = v.updated_at
                       AND c.created_at = rr.created_at
                FROM companies c
                JOIN business_identities bi ON bi.verified_company_id = c.id
                JOIN account_business_connections claimed ON claimed.id = ?
                JOIN account_business_connections cleared ON cleared.id = ?
                JOIN account_business_connection_enrichment_jobs claimed_job ON claimed_job.id = ?
                JOIN account_business_connection_enrichment_jobs cleared_job ON cleared_job.id = ?
                JOIN company_documents d ON d.id = ?
                JOIN company_document_versions v ON v.id = ?
                JOIN company_registration_requests rr ON rr.company_id = c.id
                """.trimIndent(),
                Boolean::class.java,
                uploaderConnection.connectionId,
                otherConnection.connectionId,
                requireNotNull(uploaderConnection.jobId),
                requireNotNull(otherConnection.jobId),
                fixture.documentId,
                fixture.versionId,
            ),
        ).isTrue()
    }

    @Test
    fun `uploader의 다른 번호 ACTIVE connection은 어떤 등록 write보다 먼저 충돌한다`() {
        val fixture = insertAcceptedProposal("other-number@example.com", withConnection = false)
        val connection = insertConnection(fixture.accountId, OTHER_BUSINESS_NUMBER, fixture.primaryIndustryId)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict)
        assertThat(count("companies")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM business_identities WHERE business_number = ?",
                Long::class.java,
                BUSINESS_NUMBER,
            ),
        ).isZero()
        assertThat(connectionStatus(connection.connectionId)).isEqualTo("ACTIVE")
        assertThat(connection.jobId).isNull()
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `ACTIVE 상태여도 soft-deleted Account는 등록 전에 AccountNotActive로 차단한다`() {
        val fixture = insertAcceptedProposal("deleted-account@example.com")
        jdbcTemplate.update("UPDATE accounts SET deleted_at = ? WHERE id = ?", RESULT_TIME, fixture.accountId)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.AccountNotActive)
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `다른 Account 소유 proposal은 미존재와 같은 NotFound로 가리고 등록하지 않는다`() {
        val fixture = insertAcceptedProposal("owner@example.com")
        val otherAccountId = insertAccount("not-owner@example.com")

        val outcome = port.register(command(fixture).copy(accountId = otherAccountId))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.NotFound)
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `이미 VERIFIED identity면 기존 회사 식별자 없이 충돌하고 proposal을 변경하지 않는다`() {
        val fixture = insertAcceptedProposal("verified-identity@example.com", withConnection = false)
        val existingCompanyId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name,
                         verification_status, created_at, updated_at)
                    VALUES ('CLIENT', '기존회사', ?, '기존대표', 'LEGACY', ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    BUSINESS_NUMBER,
                    BASE_TIME,
                    BASE_TIME,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO business_identities
                (business_number, status, verified_company_id, created_at, updated_at)
            VALUES (?, 'VERIFIED', ?, ?, ?)
            """.trimIndent(),
            BUSINESS_NUMBER,
            existingCompanyId,
            BASE_TIME,
            BASE_TIME,
        )

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified)
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `ACTIVE connection의 signup run 누락은 company와 문서 connection 변경을 모두 rollback한다`() {
        val fixture = insertAcceptedProposal("missing-run@example.com", withConnection = false)
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId, withProfileRun = false)

        assertThat(
            port.register(
                command(fixture, preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.FROM_1_BILLION_TO_5_BILLION),
            ),
        ).isEqualTo(CompanyRegistrationPersistenceOutcome.SignupEnrichmentNotReady)

        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(connectionStatus(connection.connectionId)).isEqualTo("ACTIVE")
        assertThat(count("account_business_connection_filter_contexts")).isEqualTo(1)
        assertThat(count("accounts")).isEqualTo(1)
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
    }

    @Test
    fun `revision과 current version 상태가 다르면 등록 row를 만들지 않는다`() {
        val fixture = insertAcceptedProposal("stale@example.com")

        assertThat(port.register(command(fixture, revision = 2)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.ProposalRevisionConflict)
        jdbcTemplate.update(
            "UPDATE company_document_versions SET status = 'VERIFICATION_PENDING' WHERE id = ?",
            fixture.versionId,
        )
        assertThat(port.register(command(fixture)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        assertThat(count("companies")).isZero()
    }

    @Test
    fun `같은 사업자번호의 동시 등록은 회사와 ADMIN을 하나만 만들고 패자는 식별자 없는 충돌을 받는다`() {
        val firstFixture = insertAcceptedProposal("concurrent-first@example.com")
        val secondFixture = insertAcceptedProposal("concurrent-second@example.com")
        val firstCommand = command(firstFixture)
        val secondCommand = command(secondFixture)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)

        try {
            val first =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    start.await()
                    port.register(firstCommand)
                }
            val second =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    start.await()
                    port.register(secondCommand)
                }
            start.countDown()

            val outcomes = listOf(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))

            assertThat(outcomes.count { it is CompanyRegistrationPersistenceOutcome.Registered }).isEqualTo(1)
            assertThat(outcomes.count { it == CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified }).isEqualTo(1)
            assertThat(count("companies")).isEqualTo(1)
            assertThat(count("company_memberships")).isEqualTo(1)
            assertThat(count("company_registration_requests")).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `현재 회사 인증은 가입에서 승격된 업종만 조회하고 주력을 바꿔도 제외한 기존 업종을 보존한다`() {
        val fixture = prepareNumberRegistration("company-industries@example.invalid")
        val secondaryId = insertIndustry("1440", "토공사업")
        seedNaraObservations(requireNotNull(fixture.connection.runId), fixture.primaryIndustryId, secondaryId)
        val company = unverifiedPort.register(unverifiedCommand(fixture)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("unused@example.invalid", withConnection = false, existingAccountId = fixture.accountId)
        val query = GetCompanyRegistrationProposalQuery(fixture.accountId, proposal.proposalId)

        assertThat(connectionStatus(fixture.connection.connectionId)).isEqualTo("CLAIMED")
        val result = getProposal.get(query)
        assertThat(requireNotNull(result.conflict).currentCompanyIndustrySelectionAllowed).isTrue()
        assertThat(result.companyProfile.registeredIndustries.map { it.code }).containsExactly("1440", "4991")
        val request =
            verifiedUseCaseCommand(
                proposal,
                primary = "1440",
                industries = listOf("1440", "4992"),
                conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
            )
        val converted = verifiedUseCase.register(request)
        assertThat(converted.companyId).isEqualTo(company.companyId)
        assertThat(converted.membershipId).isEqualTo(company.membershipId)
        assertThat(converted.positionId).isEqualTo(company.positionId)
        assertThat(verifiedUseCase.register(request)).isEqualTo(converted)
        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT i.code FROM company_industries m JOIN industries i ON i.id=m.industry_id
                WHERE m.company_id=? AND m.deleted_at IS NULL ORDER BY m.is_primary DESC, i.code
                """.trimIndent(),
                String::class.java,
                company.companyId,
            ),
        ).containsExactly("1440", "4991", "4992")
        assertThat(selectedRepresentativeIndustryId(company.companyId)).isEqualTo(secondaryId)
        assertThat(count("company_industry_provenances")).isEqualTo(2)
    }

    @Test
    fun `현재 회사 인증에서 기존 업종과 합쳐 활성 101개가 되면 전부 보존하고 중복을 빼고 100개면 허용한다`() {
        val fixture = prepareNumberRegistration("industry-limit@example.invalid")
        val extra = (1..99).map { "TEST-CAP-$it" }
        jdbcTemplate.update(
            "INSERT INTO industries (code, name, is_active) SELECT 'TEST-CAP-'||n, '검증업종'||n, TRUE FROM generate_series(1, 99) n",
        )
        val initial = CompanyRegistrationIndustries.of("4992", extra + "4992")
        val company =
            unverifiedPort.register(unverifiedCommand(fixture).copy(industries = initial))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("unused@example.invalid", withConnection = false, existingAccountId = fixture.accountId)
        val request =
            verifiedUseCaseCommand(
                proposal,
                primary = "4992",
                industries = listOf("4992", "4991"),
                conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
            )

        fun activeCodes() = requireNotNull(bidNoticeFilterSourceQueryPort.findActive(company.companyId)).industryCodes

        val before = activeCodes()
        assertThat(before).hasSize(100).contains("4992").doesNotContain("4991")
        val primary = selectedRepresentativeIndustryId(company.companyId)
        val onlyPrimary = verifiedUseCaseCommand(proposal, conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING)
        for (invalid in listOf(request, onlyPrimary)) {
            assertThatThrownBy { verifiedUseCase.register(invalid) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode.code).isEqualTo("COMPANY_REGISTRATION_INDUSTRY_LIMIT_EXCEEDED")
                }
            assertThat(activeCodes()).isEqualTo(before)
            assertThat(selectedRepresentativeIndustryId(company.companyId)).isEqualTo(primary)
            assertThat(versionStatus(proposal.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
            assertThat(count("company_registration_requests")).isZero()
        }

        jdbcTemplate.update("UPDATE industries SET is_active=FALSE WHERE code='TEST-CAP-1'")
        assertThat(verifiedUseCase.register(request).companyId).isEqualTo(company.companyId)
        assertThat(activeCodes()).hasSize(100).isEqualTo(before - "TEST-CAP-1" + "4991")
        assertThat(selectedRepresentativeIndustryId(company.companyId)).isEqualTo(primary)
    }

    @Test
    fun `현재 회사 인증에서 정보 수정 권한이 사라지면 업종 목록을 거절하고 목록 없는 요청은 허용한다`() {
        val fixture = prepareNumberRegistration("current-permissions@example.invalid")
        val secondary = insertIndustry("1440", "토공사업")
        seedNaraObservations(requireNotNull(fixture.connection.runId), fixture.primaryIndustryId, secondary)
        val initial = CompanyRegistrationIndustries.of("4991", listOf("4991", "4992"))
        val company =
            unverifiedPort.register(unverifiedCommand(fixture).copy(industries = initial))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("unused@example.invalid", withConnection = false, existingAccountId = fixture.accountId)
        val request = command(proposal, conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING)
        val query = GetCompanyRegistrationProposalQuery(fixture.accountId, proposal.proposalId)
        // 가입 시 제외한 1440과 직접 입력한 4992는 현재 보유한 나라장터 업종이 아니다.
        val before = getProposal.get(query)
        assertThat(requireNotNull(before.conflict).currentCompanyIndustrySelectionAllowed).isTrue()
        assertThat(before.companyProfile.registeredIndustries.map { it.code }).containsExactly("4991")
        jdbcTemplate.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=? AND permission_code=?",
            company.membershipId,
            CompanyPermission.COMPANY_INFORMATION_EDIT.name,
        )

        val after = getProposal.get(query)
        assertThat(requireNotNull(after.conflict).currentCompanyIndustrySelectionAllowed).isFalse()
        assertThat(after.companyProfile.registeredIndustries).isEmpty()
        assertThat(port.register(request.copy(industries = initial)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
        assertThat(versionStatus(proposal.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        assertThat(count("company_registration_requests")).isZero()
        assertThat(port.register(request)).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
    }

    @Test
    fun `직급을 생략한 인증은 지정한 현재 회사와 소속만 전환하고 같은 요청이면 재사용한다`() {
        val owner = prepareNumberRegistration("existing-position@example.com")
        val company = unverifiedPort.register(unverifiedCommand(owner)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal =
            insertAcceptedProposal("unused@example.com", withConnection = false, existingAccountId = owner.accountId)
        val key = UUID.randomUUID()
        val reuse = CompanyRegistrationConflictChoice.REUSE_EXISTING
        val correct = command(proposal, idempotencyKey = key, conflictChoice = reuse, verifyCurrentCompanyId = company.companyId)
        val wrong = command(proposal, idempotencyKey = key, conflictChoice = reuse, verifyCurrentCompanyId = company.companyId + 1)

        assertThat(port.register(wrong)).isEqualTo(CompanyRegistrationPersistenceOutcome.StateConflict)
        assertThat(count("company_registration_requests")).isZero()

        val converted = port.register(correct) as CompanyRegistrationPersistenceOutcome.Registered
        assertThat(converted.registrationMode).isEqualTo(CompanyRegistrationMode.CONVERTED)
        assertThat(converted.companyId).isEqualTo(company.companyId)
        assertThat(converted.membershipId).isEqualTo(company.membershipId)
        assertThat(converted.positionId).isEqualTo(company.positionId)
        assertThat(converted.representative).isEqualTo(company.representative)
        assertThat(converted.positionName).isEqualTo(company.positionName)
        assertThat(converted.permissions.toSet()).hasSize(15)
        assertThat(port.register(correct)).isEqualTo(converted.copy(replayed = true))
        assertThat(port.register(wrong)).isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
        assertThat(port.register(command(proposal, idempotencyKey = key, conflictChoice = reuse)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
    }

    @Test
    fun `번호로 등록한 미인증 회사는 구성원과 기존 업종 근거를 보존한 채 같은 회사 ID로 인증된다`() {
        val numberFixture = prepareNumberRegistration("convert@example.com")
        val secondaryIndustryId = insertIndustry("1440", "토공사업")
        seedNaraObservations(
            requireNotNull(numberFixture.connection.runId),
            numberFixture.primaryIndustryId,
            secondaryIndustryId,
            representativeIndustryId = secondaryIndustryId,
        )
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture, regionId = regionId("44710")))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val beforeProvenances = count("company_industry_provenances")
        val beforeMemberships = count("company_memberships")
        val beforePositions = count("company_positions")
        val beforePermissions = count("company_membership_permissions")
        assertThat(connectionStatus(numberFixture.connection.connectionId)).isEqualTo("CLAIMED")

        val proposal =
            insertAcceptedProposal(
                "unused@example.com",
                withConnection = false,
                existingAccountId = numberFixture.accountId,
            )
        val key = UUID.randomUUID()
        val request =
            command(
                proposal,
                idempotencyKey = key,
                preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION,
                conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
            )

        val invalid = CompanyRegistrationIndustries.of("4991", listOf("4991", "9911"))
        assertThatThrownBy { port.register(request.copy(industries = invalid)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE) }
        assertThat(count("company_industry_provenances")).isEqualTo(beforeProvenances)

        val converted = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered
        val replay = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(converted.companyId).isEqualTo(unverified.companyId)
        assertThat(converted.membershipId).isEqualTo(unverified.membershipId)
        assertThat(converted.positionId).isEqualTo(unverified.positionId)
        assertThat(converted.registrationMode).isEqualTo(CompanyRegistrationMode.CONVERTED)
        assertThat(converted.permissions.toSet()).hasSize(15)
        assertThat(replay).isEqualTo(converted.copy(replayed = true))
        assertThat(count("company_memberships")).isEqualTo(beforeMemberships)
        assertThat(count("company_positions")).isEqualTo(beforePositions)
        assertThat(count("company_membership_permissions")).isEqualTo(beforePermissions)
        assertThat(count("company_industry_provenances")).isEqualTo(beforeProvenances)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT company_name, base_address, detail_address, phone FROM companies WHERE id=?",
                converted.companyId,
            ),
        ).containsEntry("company_name", "(주)테스트건설")
            .containsEntry("base_address", "서울특별시 강남구")
            .containsEntry("detail_address", null)
            .containsEntry("phone", "02-0000-0000")
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT verification_status='VERIFIED'
                       AND company_name='(주)테스트건설'
                       AND representative_name='테스트대표'
                       AND opening_date=DATE '2020-01-01'
                       AND region_id=?
                       AND preferred_bid_notice_amount_range='FROM_100_MILLION_TO_500_MILLION'
                FROM companies WHERE id=?
                """.trimIndent(),
                Boolean::class.java,
                regionId("11680"),
                converted.companyId,
            ),
        ).isTrue()
        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT industry_id, is_primary, value_source
                FROM company_industries
                WHERE company_id=? AND deleted_at IS NULL
                ORDER BY industry_id
                """.trimIndent(),
                converted.companyId,
            ),
        ).containsExactlyInAnyOrder(
            mapOf("industry_id" to numberFixture.primaryIndustryId, "is_primary" to true, "value_source" to "USER_CONFIRMED"),
            mapOf("industry_id" to secondaryIndustryId, "is_primary" to false, "value_source" to "USER_CONFIRMED"),
        )
        assertThat(selectedRepresentativeIndustryId(converted.companyId)).isEqualTo(numberFixture.primaryIndustryId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_industry_history WHERE company_id=? AND value_source='USER_CONFIRMED'",
                Long::class.java,
                converted.companyId,
            ),
        ).isPositive()
    }

    @Test
    fun `현재 미인증 회사와 증명서 번호가 다르면 번호 정정 선택을 명시해야 한다`() {
        val fixture = prepareCorrectionRegistration("correction-choice-required@example.com")

        val outcome = port.register(command(fixture.proposal))

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceRequired)
        assertCorrectionNotStarted(fixture)
    }

    @Test
    fun `현재 회사 인증을 허용해도 번호 정정과 함께 업종을 변경할 수 없다`() {
        val fixture = prepareCorrectionRegistration("correction-industry@example.invalid")
        val request =
            command(fixture.proposal, correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED)
                .copy(industries = CompanyRegistrationIndustries.of("4991", listOf("4991")))

        assertThat(port.register(request)).isEqualTo(CompanyRegistrationPersistenceOutcome.StateConflict)
        assertCorrectionNotStarted(fixture)
    }

    @Test
    fun `회사 재사용 선택과 번호 정정 선택을 함께 보내면 어느 경로도 시작하지 않는다`() {
        val fixture = prepareCorrectionRegistration("correction-exclusive@example.com")

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.RegistrationChoicesMutuallyExclusive)
        assertCorrectionNotStarted(fixture)
    }

    @Test
    fun `같은 번호에는 번호 정정 선택을 사용할 수 없다`() {
        val numberFixture = prepareNumberRegistration("correction-same-number@example.com")
        unverifiedPort.register(unverifiedCommand(numberFixture))
        val proposal =
            insertAcceptedProposal(
                "unused@example.com",
                withConnection = false,
                existingAccountId = numberFixture.accountId,
            )

        val outcome =
            port.register(
                command(
                    proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceNotAllowed)
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `인증 근거 삭제 후 등록 이력이 남으면 다른 번호 정정을 제안하지 않는다`() {
        val next = afterEvidenceDeletion()
        assertThatThrownBy {
            proposalUseCase.get(GetCompanyRegistrationProposalQuery(next.accountId, next.proposalId))
        }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CONFLICT)
        }
    }

    @Test
    fun `인증 근거 삭제 후 이전 번호를 참조하는 등록 이력이 있으면 정정을 거절하고 이력을 보존한다`() {
        val next = afterEvidenceDeletion()
        val correction = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED
        assertThat(port.register(command(next, correctionChoice = correction)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
        assertThat(count("company_registration_requests")).isEqualTo(1)
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `회사 잠금 후 인증 근거를 삭제한 회사의 등록 이력을 확인하고 번호 정정을 거절한다`() {
        afterEvidenceDeletion()
        val companyId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM companies WHERE business_number=? AND verification_status='UNVERIFIED' AND deleted_at IS NULL",
                    Long::class.java,
                    BUSINESS_NUMBER,
                ),
            )
        val outcome =
            TransactionTemplate(transactionManager).execute {
                CompanyBusinessNumberCorrectionWriter().correct(
                    dsl,
                    companyId,
                    BusinessNumber(BUSINESS_NUMBER),
                    BusinessNumber(OTHER_BUSINESS_NUMBER),
                    RESULT_TIME,
                )
            }

        assertThat(outcome).isEqualTo(CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged)
        assertThat(jdbcTemplate.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId))
            .isEqualTo(BUSINESS_NUMBER)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `인증 근거 삭제 후 등록 이력이 남아도 같은 번호로 다시 인증할 수 있다`() {
        val next = afterEvidenceDeletion(BUSINESS_NUMBER)
        val proposal = proposalUseCase.get(GetCompanyRegistrationProposalQuery(next.accountId, next.proposalId))
        assertThat(proposal.businessNumberCorrection).isNull()
        val result = port.register(command(next, conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING))
        assertThat(result).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        assertThat(count("company_registration_requests")).isEqualTo(2)
        assertThat(count("companies")).isEqualTo(1)
    }

    private fun afterEvidenceDeletion(number: String = OTHER_BUSINESS_NUMBER): ProposalFixture {
        val first = insertAcceptedProposal("previous@example.invalid")
        assertThat(port.register(command(first))).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
        deletionPort.delete(DeleteCompanyDocumentPersistenceCommand(first.accountId, first.documentId))
        return insertAcceptedProposal(
            "unused@example.invalid",
            withConnection = false,
            existingAccountId = first.accountId,
            businessNumber = number,
        )
    }

    @Test
    fun `현재 회사가 인증됐다면 다른 번호 정정 선택보다 현재 회사 오류를 우선한다`() {
        val firstProposal = insertAcceptedProposal("verified-current@example.com")
        port.register(command(firstProposal))
        val secondProposal =
            insertAcceptedProposal(
                "unused@example.com",
                withConnection = false,
                existingAccountId = firstProposal.accountId,
                businessNumber = OTHER_BUSINESS_NUMBER,
            )

        val outcome =
            port.register(
                command(
                    secondProposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany)
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `번호 정정 인증은 같은 회사와 소속을 보존하고 완료 결과 재요청에서 정리를 반복하지 않는다`() {
        val fixture = prepareCorrectionRegistration("correction-success@example.com")
        val membershipCount = count("company_memberships")
        val positionCount = count("company_positions")
        val permissionCount = count("company_membership_permissions")
        val oldRequestCount = count("unverified_company_registration_requests")
        val key = UUID.randomUUID()
        val request =
            command(
                fixture.proposal,
                idempotencyKey = key,
                preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.FROM_1_BILLION_TO_5_BILLION,
                correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
            )

        val registered = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered
        val replay = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isEqualTo(fixture.companyId)
        assertThat(registered.membershipId).isEqualTo(fixture.membershipId)
        assertThat(registered.positionId).isEqualTo(fixture.positionId)
        assertThat(registered.registrationMode).isEqualTo(CompanyRegistrationMode.CONVERTED)
        assertThat(replay).isEqualTo(registered.copy(replayed = true))
        assertThat(count("company_memberships")).isEqualTo(membershipCount)
        assertThat(count("company_positions")).isEqualTo(positionCount)
        assertThat(count("company_membership_permissions")).isEqualTo(permissionCount)
        assertThat(count("unverified_company_registration_requests")).isEqualTo(oldRequestCount)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT business_number, verification_status, preferred_bid_notice_amount_range FROM companies WHERE id=?",
                fixture.companyId,
            ),
        ).containsEntry("business_number", OTHER_BUSINESS_NUMBER)
            .containsEntry("verification_status", "VERIFIED")
            .containsEntry("preferred_bid_notice_amount_range", "ANY")
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status, unverified_company_id, verified_company_id FROM business_identities WHERE business_number=?",
                BUSINESS_NUMBER,
            ),
        ).containsEntry("status", "UNVERIFIED")
            .containsEntry("unverified_company_id", null)
            .containsEntry("verified_company_id", null)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status, unverified_company_id, verified_company_id FROM business_identities WHERE business_number=?",
                OTHER_BUSINESS_NUMBER,
            ),
        ).containsEntry("status", "VERIFIED")
            .containsEntry("unverified_company_id", null)
            .containsEntry("verified_company_id", fixture.companyId)
        assertThat(connectionStatus(fixture.oldConnectionId)).isEqualTo("CLAIMED")
        assertThat(connectionStatus(fixture.targetConnectionId)).isEqualTo("CLAIMED")
    }

    @Test
    fun `조회 연결이 없는 번호 정정은 증명서 정보만으로 같은 회사를 인증한다`() {
        val fixture = prepareDocumentOnlyCorrectionRegistration("correction-document-only@example.com")

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(outcome.companyId).isEqualTo(fixture.companyId)
        assertThat(outcome.membershipId).isEqualTo(fixture.membershipId)
        assertThat(outcome.positionId).isEqualTo(fixture.positionId)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT business_number,verification_status FROM companies WHERE id=?",
                fixture.companyId,
            ),
        ).containsEntry("business_number", OTHER_BUSINESS_NUMBER)
            .containsEntry("verification_status", "VERIFIED")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industries WHERE company_id=? AND value_source='AUTO_INITIAL' AND deleted_at IS NULL",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_construction_capability_entries WHERE company_id=? AND is_active=TRUE",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_public_certification_values WHERE company_id=? AND is_active=TRUE",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_procurement_performance_observations WHERE company_id=? AND detached_at IS NULL",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(connectionStatus(fixture.oldConnectionId)).isEqualTo("CLAIMED")
    }

    @Test
    fun `정정 대상 조회가 모두 자료 없음으로 끝났어도 증명서 정보로 인증한다`() {
        val fixture = prepareCorrectionRegistration("correction-target-no-data@example.com")
        jdbcTemplate.update(
            "UPDATE company_profile_enrichment_steps SET status='NO_DATA', report_snapshot_id=NULL WHERE run_id=?",
            fixture.targetRunId,
        )

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(outcome.companyId).isEqualTo(fixture.companyId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industries WHERE company_id=? AND value_source='AUTO_INITIAL' AND deleted_at IS NULL",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_construction_capability_entries WHERE company_id=? AND is_active=TRUE",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_public_certification_values WHERE company_id=? AND is_active=TRUE",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_procurement_performance_observations WHERE company_id=? AND detached_at IS NULL",
                Long::class.java,
                fixture.companyId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT is_primary,value_source,confirmed_by_account_id FROM company_industries " +
                    "WHERE company_id=? AND industry_id=? AND deleted_at IS NULL",
                fixture.companyId,
                fixture.proposal.primaryIndustryId,
            ),
        ).containsEntry("is_primary", false)
            .containsEntry("value_source", "USER_CONFIRMED")
            .containsEntry("confirmed_by_account_id", fixture.proposal.accountId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_history history " +
                    "JOIN company_industries industry ON industry.id=history.company_industry_id " +
                    "WHERE industry.company_id=? AND industry.industry_id=? AND history.action='ADD'",
                Long::class.java,
                fixture.companyId,
                fixture.proposal.primaryIndustryId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `정정 대상 연결은 있지만 가입 조회가 없으면 기존 준비 중 응답을 유지한다`() {
        val fixture = prepareDocumentOnlyCorrectionRegistration("correction-target-missing-run@example.com")
        val targetConnection =
            insertConnection(
                fixture.proposal.accountId,
                OTHER_BUSINESS_NUMBER,
                fixture.proposal.primaryIndustryId,
                withProfileRun = false,
            )

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.SignupEnrichmentNotReady)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT business_number,verification_status FROM companies WHERE id=?",
                fixture.companyId,
            ),
        ).containsEntry("business_number", BUSINESS_NUMBER)
            .containsEntry("verification_status", "UNVERIFIED")
        assertThat(connectionStatus(targetConnection.connectionId)).isEqualTo("ACTIVE")
        assertThat(versionStatus(fixture.proposal.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `번호 정정 인증은 새 번호의 나라장터와 공공조달 자료만 자동 정보로 반영한다`() {
        val fixture = prepareCorrectionRegistration("correction-target-profile@example.com")
        val secondaryIndustryId = insertIndustry("1440", "토공사업")
        seedNaraObservations(fixture.oldRunId, fixture.proposal.primaryIndustryId, secondaryIndustryId)
        seedNaraObservations(fixture.targetRunId, fixture.proposal.primaryIndustryId, secondaryIndustryId)
        val targetSnapshotId = seedReportSnapshot(fixture.targetRunId, secondaryIndustryId, OTHER_BUSINESS_NUMBER)

        val registered =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM company_industries industry
                JOIN company_industry_provenances provenance
                  ON provenance.company_industry_id=industry.id
                WHERE industry.company_id=? AND industry.industry_id=?
                  AND industry.value_source='AUTO_INITIAL' AND industry.deleted_at IS NULL
                  AND provenance.source_run_id=?
                """.trimIndent(),
                Long::class.java,
                registered.companyId,
                secondaryIndustryId,
                fixture.targetRunId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_observations WHERE run_id=?",
                Long::class.java,
                fixture.oldRunId,
            ),
        ).isEqualTo(3L)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM company_construction_capability_entries entry
                JOIN company_construction_capability_provenances provenance
                  ON provenance.capability_entry_id=entry.id
                WHERE entry.company_id=? AND entry.value_source='AUTO_INITIAL' AND entry.is_active=TRUE
                  AND provenance.source_snapshot_id=?
                """.trimIndent(),
                Long::class.java,
                registered.companyId,
                targetSnapshotId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `나라장터 업종과 사용자 선택이 다르면 두 업종을 출처 그대로 같은 목록에 둔다`() {
        val fixture = prepareCorrectionRegistration("correction-primary-source-preservation@example.com")
        val automaticRepresentativeIndustryId = insertIndustry("1440", "토공사업")
        seedSingleNaraObservation(
            fixture.targetRunId,
            automaticRepresentativeIndustryId,
            "1440",
            "토공사업",
        )
        val targetStepId = stepId(fixture.targetRunId, "NARA_REGISTERED_INDUSTRIES")
        val representativeObservationId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM company_industry_observations WHERE run_id=? AND matched_industry_id=?",
                    Long::class.java,
                    fixture.targetRunId,
                    automaticRepresentativeIndustryId,
                ),
            )

        val registered =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        val automaticRepresentative =
            jdbcTemplate.queryForMap(
                "SELECT id,is_primary,value_source,source_run_id,source_step_id,source_observation_id," +
                    "confirmed_by_account_id FROM company_industries WHERE company_id=? AND industry_id=? AND deleted_at IS NULL",
                registered.companyId,
                automaticRepresentativeIndustryId,
            )
        val automaticMembershipId = automaticRepresentative["id"] as Long
        assertThat(automaticRepresentative)
            .containsEntry("is_primary", true)
            .containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_run_id", fixture.targetRunId)
            .containsEntry("source_step_id", targetStepId)
            .containsEntry("source_observation_id", representativeObservationId)
            .containsEntry("confirmed_by_account_id", null)
        val selectedMembership =
            jdbcTemplate.queryForMap(
                "SELECT id,is_primary,value_source,source_run_id,source_step_id,source_observation_id," +
                    "confirmed_by_account_id FROM company_industries " +
                    "WHERE company_id=? AND industry_id=? AND deleted_at IS NULL",
                registered.companyId,
                fixture.proposal.primaryIndustryId,
            )
        assertThat(selectedMembership)
            .containsEntry("is_primary", false)
            .containsEntry("value_source", "USER_CONFIRMED")
            .containsEntry("source_run_id", null)
            .containsEntry("source_step_id", null)
            .containsEntry("source_observation_id", null)
            .containsEntry("confirmed_by_account_id", fixture.proposal.accountId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_history WHERE company_industry_id=?",
                Long::class.java,
                automaticMembershipId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT action,before_active,after_active,before_primary,after_primary,value_source," +
                    "confirmed_by_account_id FROM company_industry_history WHERE company_industry_id=?",
                selectedMembership["id"] as Long,
            ),
        ).containsEntry("action", "ADD")
            .containsEntry("before_active", false)
            .containsEntry("after_active", true)
            .containsEntry("before_primary", false)
            .containsEntry("after_primary", false)
            .containsEntry("value_source", "USER_CONFIRMED")
            .containsEntry("confirmed_by_account_id", fixture.proposal.accountId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_provenances " +
                    "WHERE company_industry_id=? AND source_observation_id=?",
                Long::class.java,
                automaticMembershipId,
                representativeObservationId,
            ),
        ).isEqualTo(1L)
        assertThat(requireNotNull(bidNoticeFilterSourceQueryPort.findActive(registered.companyId)).industryCodes)
            .containsExactlyInAnyOrder("1440", "4991")
    }

    @Test
    fun `사용자 선택이 나라장터 업종과 같으면 자동 업종과 이력을 바꾸지 않고 재요청도 중복을 만들지 않는다`() {
        val fixture = prepareCorrectionRegistration("correction-same-industry-replay@example.com")
        seedSingleNaraObservation(
            fixture.targetRunId,
            fixture.proposal.primaryIndustryId,
            "4991",
            "금속창호공사업",
        )
        val command =
            command(
                fixture.proposal,
                correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
            )

        val first = port.register(command) as CompanyRegistrationPersistenceOutcome.Registered
        val membership =
            jdbcTemplate.queryForMap(
                "SELECT id,is_primary,value_source,source_run_id,source_observation_id,confirmed_by_account_id,version " +
                    "FROM company_industries WHERE company_id=? AND industry_id=? AND deleted_at IS NULL",
                first.companyId,
                fixture.proposal.primaryIndustryId,
            )
        val second = port.register(command) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(second.replayed).isTrue()
        assertThat(membership)
            .containsEntry("is_primary", true)
            .containsEntry("value_source", "AUTO_INITIAL")
            .containsEntry("source_run_id", fixture.targetRunId)
            .containsEntry("confirmed_by_account_id", null)
            .containsEntry("version", 1L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industries WHERE company_id=? AND industry_id=?",
                Long::class.java,
                first.companyId,
                fixture.proposal.primaryIndustryId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_history WHERE company_industry_id=?",
                Long::class.java,
                membership["id"] as Long,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_provenances WHERE company_industry_id=?",
                Long::class.java,
                membership["id"] as Long,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `번호 이동 뒤 문서관리 권한 재검사에 실패하면 회사와 두 번호가 모두 원상태로 돌아간다`() {
        val fixture = prepareCorrectionRegistration("correction-permission@example.com")
        jdbcTemplate.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=? AND permission_code=?",
            fixture.membershipId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
        )

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
        assertCorrectionNotStarted(fixture)
    }

    @Test
    fun `정정 대상 번호가 이미 인증됐으면 현재 회사 번호 이동 없이 기존 인증 오류로 끝난다`() {
        val fixture = prepareCorrectionRegistration("correction-target-verified@example.com")
        val verifiedCompanyId = insertLegacyCompany(OTHER_BUSINESS_NUMBER)
        jdbcTemplate.update(
            "UPDATE business_identities SET status='VERIFIED', verified_company_id=?, unverified_company_id=NULL WHERE business_number=?",
            verifiedCompanyId,
            OTHER_BUSINESS_NUMBER,
        )

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT business_number FROM companies WHERE id=?",
                String::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(BUSINESS_NUMBER)
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `정정 대상 번호를 다른 미인증 회사가 사용 중이면 현재 회사를 변경하지 않는다`() {
        val fixture = prepareCorrectionRegistration("correction-target-unverified@example.com")
        val targetOwner = prepareNumberRegistration("target-owner@example.com", OTHER_BUSINESS_NUMBER)
        unverifiedPort.register(unverifiedCommand(targetOwner))

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT business_number FROM companies WHERE id=?",
                String::class.java,
                fixture.companyId,
            ),
        ).isEqualTo(BUSINESS_NUMBER)
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `병합 검토 이력이 있는 미인증 회사는 번호를 변경하지 않는다`() {
        val fixture = prepareCorrectionRegistration("correction-merge-history@example.com")
        insertCorrectionMergeHistory(fixture)

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
        assertCorrectionNotStarted(fixture)
    }

    @Test
    fun `번호 이동 뒤 증명서 revision 재검사가 실패하면 모든 번호 변경을 되돌린다`() {
        val fixture = prepareCorrectionRegistration("correction-revision@example.com")

        val outcome =
            port.register(
                command(
                    fixture.proposal,
                    revision = 2,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        assertThat(outcome).isEqualTo(CompanyRegistrationPersistenceOutcome.ProposalRevisionConflict)
        assertCorrectionNotStarted(fixture)
    }

    @Test
    fun `예비 확인 뒤 증명서 번호가 바뀌면 잠근 근거 재검사에서 모든 변경을 되돌린다`() {
        val fixture = prepareCorrectionRegistration("correction-number-race@example.com")
        val identityLocked = CountDownLatch(1)
        val releaseIdentity = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val blocker =
                executor.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbcTemplate.queryForObject(
                            "SELECT business_number FROM business_identities WHERE business_number=? FOR UPDATE",
                            String::class.java,
                            BUSINESS_NUMBER,
                        )
                        identityLocked.countDown()
                        releaseIdentity.await(10, TimeUnit.SECONDS)
                    }
                }
            assertThat(identityLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val registration =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    port.register(
                        command(
                            fixture.proposal,
                            correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                        ),
                    )
                }
            assertThat(waitForDatabaseLock()).isTrue()
            jdbcTemplate.update(
                """
                UPDATE business_registration_ocr_results
                SET business_number_normalized=?
                WHERE id=(SELECT ocr_result_id FROM business_registration_verification_results WHERE id=?)
                """.trimIndent(),
                CHANGED_BUSINESS_NUMBER,
                fixture.proposal.proposalId,
            )
            releaseIdentity.countDown()

            assertThat(registration.get(15, TimeUnit.SECONDS))
                .isEqualTo(CompanyRegistrationPersistenceOutcome.StateConflict)
            blocker.get(5, TimeUnit.SECONDS)
            assertCorrectionNotStarted(fixture)
        } finally {
            releaseIdentity.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `대상 자료의 번호가 다르면 정리 이후 실패해도 번호와 실적 연결을 모두 되돌린다`() {
        val fixture = prepareCorrectionRegistration("correction-rollback@example.com")
        val rollbackState = seedCorrectionRollbackState(fixture)
        val observationId = seedReusedPerformanceObservation(fixture.targetRunId)

        assertThatThrownBy {
            port.register(
                command(
                    fixture.proposal,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertCorrectionNotStarted(fixture)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT detached_at IS NULL FROM company_procurement_performance_observations WHERE id=?",
                Boolean::class.java,
                observationId,
            ),
        ).isTrue()
        assertCorrectionRollbackState(rollbackState)
    }

    @Test
    fun `번호 정정과 관리자 조회 완료는 회사부터 잠가 교착 없이 정정 결과만 남긴다`() {
        val fixture = prepareDocumentOnlyCorrectionRegistration("correction-admin-completion-lock@example.com")
        val adminRun =
            createAdminRefreshRun.create(
                CreateCompanyProfileAdminRefreshRunCommand(
                    fixture.proposal.accountId,
                    fixture.companyId,
                    UUID.randomUUID(),
                ),
            )
        val claim = requireNotNull(completeEnrichmentStep.claimNext(UUID.randomUUID()))
        assertThat(claim.runId).isEqualTo(adminRun.id)
        val oldAutomaticIndustryId = insertIndustry("1440", "기존 자동 업종")
        val automaticIndustryId =
            seedAutomaticIndustryForRun(
                fixture.companyId,
                adminRun.id,
                oldAutomaticIndustryId,
            )
        val proposalLocked = CountDownLatch(1)
        val releaseProposal = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val blocker =
                executor.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbcTemplate.queryForObject(
                            "SELECT id FROM business_registration_verification_results WHERE id=? FOR UPDATE",
                            UUID::class.java,
                            fixture.proposal.proposalId,
                        )
                        proposalLocked.countDown()
                        releaseProposal.await(10, TimeUnit.SECONDS)
                    }
                }
            assertThat(proposalLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val correction =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    port.register(
                        command(
                            fixture.proposal,
                            correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                        ),
                    )
                }
            assertThat(waitForBlockedDatabaseTransactions(1)).isTrue()
            val completion =
                executor.submit<CompanyProfileEnrichmentStepCommitResult> {
                    completeEnrichmentStep.completeWithResult(
                        claim,
                        CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
                    )
                }
            assertThat(waitForBlockedDatabaseTransactions(2)).isTrue()
            releaseProposal.countDown()

            assertThat(correction.get(15, TimeUnit.SECONDS))
                .isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
            assertThat(completion.get(15, TimeUnit.SECONDS))
                .isEqualTo(CompanyProfileEnrichmentStepCommitResult.Discarded)
            blocker.get(5, TimeUnit.SECONDS)
            assertThat(
                jdbcTemplate.queryForMap(
                    "SELECT status,completed_steps FROM company_profile_enrichment_runs WHERE id=?",
                    adminRun.id,
                ),
            ).containsEntry("status", "CANCELLED")
                .containsEntry("completed_steps", 3)
            assertThat(
                jdbcTemplate.queryForList(
                    "SELECT status FROM company_profile_enrichment_steps WHERE run_id=?",
                    String::class.java,
                    adminRun.id,
                ),
            ).containsOnly("CANCELLED")
            assertThat(
                jdbcTemplate.queryForMap(
                    "SELECT deleted_at,version FROM company_industries WHERE id=?",
                    automaticIndustryId,
                ),
            ).containsEntry("version", 2L)
                .doesNotContainEntry("deleted_at", null)
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM company_industries WHERE company_id=? AND value_source='AUTO_INITIAL' " +
                        "AND deleted_at IS NULL",
                    Long::class.java,
                    fixture.companyId,
                ),
            ).isZero()
        } finally {
            releaseProposal.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `실적 재사용 초기화와 번호 정정은 작업을 먼저 끝낸 뒤 기존 번호 실적을 모두 제외한다`() {
        val fixture = prepareDocumentOnlyCorrectionRegistration("correction-performance-reuse-lock@example.com")
        val claim = prepareAdminPerformanceClaim(fixture)
        val observationId = insertReusableCompanyPerformanceObservation(fixture)
        val observationLocked = CountDownLatch(1)
        val releaseObservation = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val blocker =
                executor.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbcTemplate.queryForObject(
                            "SELECT id FROM company_procurement_performance_observations WHERE id=? FOR UPDATE",
                            UUID::class.java,
                            observationId,
                        )
                        observationLocked.countDown()
                        releaseObservation.await(10, TimeUnit.SECONDS)
                    }
                }
            assertThat(observationLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val initialization =
                executor.submit<Boolean> {
                    performancePeriodTransactionService.initializeAndReuse(
                        claim,
                        CompanyProfileEnrichmentTargetBusinessNumber(BUSINESS_NUMBER),
                    )
                }
            assertThat(waitForBlockedDatabaseTransactions(1)).isTrue()
            val correction = executor.submit<CompanyRegistrationPersistenceOutcome> { registerCorrection(fixture) }
            assertThat(waitForBlockedDatabaseTransactions(2)).isTrue()
            releaseObservation.countDown()

            assertThat(initialization.get(15, TimeUnit.SECONDS)).isTrue()
            assertThat(correction.get(15, TimeUnit.SECONDS))
                .isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
            blocker.get(5, TimeUnit.SECONDS)
            assertCancelledAdminPerformanceRun(claim.runId)
            assertNoCurrentPerformance(fixture.companyId)
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT detached_at IS NOT NULL FROM company_procurement_performance_observations WHERE id=?",
                    Boolean::class.java,
                    observationId,
                ),
            ).isTrue()
        } finally {
            releaseObservation.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `새 실적 기록과 번호 정정이 겹치면 기록을 마친 행까지 기존 번호 실적에서 제외한다`() {
        val fixture = prepareDocumentOnlyCorrectionRegistration("correction-performance-record-lock@example.com")
        val claim = prepareAdminPerformanceClaim(fixture)
        assertThat(
            performancePeriodTransactionService.initializeAndReuse(
                claim,
                CompanyProfileEnrichmentTargetBusinessNumber(BUSINESS_NUMBER),
            ),
        ).isTrue()
        val candidate = requireNotNull(performancePeriodTransactionService.findNextCandidate(claim))
        val reservation = requireNotNull(performancePeriodTransactionService.renewAndReserve(claim, candidate))
        val periodLocked = CountDownLatch(1)
        val releasePeriod = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val blocker =
                executor.submit {
                    TransactionTemplate(transactionManager).executeWithoutResult {
                        jdbcTemplate.queryForObject(
                            "SELECT id FROM company_procurement_performance_period_results WHERE id=? FOR UPDATE",
                            UUID::class.java,
                            reservation.id,
                        )
                        periodLocked.countDown()
                        releasePeriod.await(10, TimeUnit.SECONDS)
                    }
                }
            assertThat(periodLocked.await(5, TimeUnit.SECONDS)).isTrue()
            val recording =
                executor.submit<Boolean> {
                    performancePeriodTransactionService.record(
                        claim,
                        reservation,
                        PublicProcurementPerformanceResult.Found(
                            RESULT_TIME,
                            PublicProcurementPerformanceValue("전체", BigInteger.ONE, BigInteger.TEN, RESULT_TIME),
                        ),
                    )
                }
            assertThat(waitForBlockedDatabaseTransactions(1)).isTrue()
            val correction = executor.submit<CompanyRegistrationPersistenceOutcome> { registerCorrection(fixture) }
            assertThat(waitForBlockedDatabaseTransactions(2)).isTrue()
            releasePeriod.countDown()

            assertThat(recording.get(15, TimeUnit.SECONDS)).isTrue()
            assertThat(correction.get(15, TimeUnit.SECONDS))
                .isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
            blocker.get(5, TimeUnit.SECONDS)
            assertCancelledAdminPerformanceRun(claim.runId)
            assertNoCurrentPerformance(fixture.companyId)
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM company_procurement_performance_observations WHERE run_id=? AND detached_at IS NOT NULL",
                    Long::class.java,
                    claim.runId,
                ),
            ).isEqualTo(1L)
        } finally {
            releasePeriod.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `서로 반대 번호로 정정하는 두 요청은 교착 없이 모두 안전한 충돌로 끝난다`() {
        val firstNumber = prepareNumberRegistration("opposite-first@example.com", BUSINESS_NUMBER)
        val firstCompany =
            unverifiedPort.register(unverifiedCommand(firstNumber))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val secondNumber = prepareNumberRegistration("opposite-second@example.com", OTHER_BUSINESS_NUMBER)
        val secondCompany =
            unverifiedPort.register(unverifiedCommand(secondNumber))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val firstProposal =
            insertAcceptedProposal(
                "unused-first@example.com",
                withConnection = false,
                existingAccountId = firstNumber.accountId,
                businessNumber = OTHER_BUSINESS_NUMBER,
            )
        val secondProposal =
            insertAcceptedProposal(
                "unused-second@example.com",
                withConnection = false,
                existingAccountId = secondNumber.accountId,
                businessNumber = BUSINESS_NUMBER,
            )
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val requests = listOf(firstProposal, secondProposal)
            val futures =
                requests.map { proposal ->
                    executor.submit<CompanyRegistrationPersistenceOutcome> {
                        ready.countDown()
                        start.await(5, TimeUnit.SECONDS)
                        port.register(
                            command(
                                proposal,
                                correctionChoice =
                                    CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                            ),
                        )
                    }
                }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            assertThat(futures.map { it.get(15, TimeUnit.SECONDS) })
                .containsOnly(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT business_number FROM companies WHERE id=?",
                    String::class.java,
                    firstCompany.companyId,
                ),
            ).isEqualTo(BUSINESS_NUMBER)
            assertThat(
                jdbcTemplate.queryForObject(
                    "SELECT business_number FROM companies WHERE id=?",
                    String::class.java,
                    secondCompany.companyId,
                ),
            ).isEqualTo(OTHER_BUSINESS_NUMBER)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun mergeReviewUsesPersistedTimeAfterRealRegistrationWithLaggingClock() {
        val owner = prepareNumberRegistration("clock-source@example.com")
        val source = unverifiedPort.register(unverifiedCommand(owner)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("clock-verifier@example.com")
        val target =
            port.register(
                command(
                    proposal,
                    conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                    conflictProtectionDueAt = OffsetDateTime.now().plusDays(7),
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered
        val caseId = requireNotNull(target.conflict).caseId
        val createdAt =
            jdbcTemplate.queryForObject(
                "SELECT created_at FROM company_merge_cases WHERE id=?",
                OffsetDateTime::class.java,
                caseId,
            )!!
        val openedAt = createdAt.plusSeconds(1)
        val opened =
            mergeProposals.respond(
                RespondToCompanyMergeProposalPersistenceCommand(
                    owner.accountId,
                    source.companyId,
                    caseId,
                    requireNotNull(target.conflict).revision,
                    CompanyMergeProposalResponseDecision.ACCEPT,
                    null,
                    openedAt,
                ),
            ) as CompanyMergePersistenceOutcome.Success
        // 실제 등록은 DB 시각으로 생성한다. 실제 검토 서비스만 느린 Clock으로 호출해 혼용을 결정적으로 재현한다.
        val lagging =
            CompanyMergeReviewService(mergeCommands, mergeQueries, Clock.fixed(createdAt.minusSeconds(1).toInstant(), createdAt.offset))
        val result =
            lagging.decideMember(
                DecideCompanyMergeMemberCommand(
                    proposal.accountId,
                    target.companyId,
                    caseId,
                    source.membershipId,
                    opened.revision,
                    CompanyMergeMemberReviewDecision.REJECT,
                    null,
                ),
            )
        assertThat(result.revision).isEqualTo(opened.revision + 1)
        val timestamps =
            jdbcTemplate.queryForMap(
                "SELECT c.created_at,c.updated_at,d.decided_at FROM company_merge_cases c " +
                    "JOIN company_merge_member_decisions d ON d.case_id=c.id WHERE c.id=?",
                caseId,
            )
        assertThat((timestamps["updated_at"] as java.sql.Timestamp).toInstant()).isEqualTo(openedAt.toInstant())
        assertThat((timestamps["decided_at"] as java.sql.Timestamp).toInstant()).isEqualTo(openedAt.toInstant())
    }

    @Test
    fun `외부 인증자가 합치기를 제안하면 별도 인증 회사와 미개시 CROSS case를 만든다`() {
        val numberFixture = prepareNumberRegistration("existing-owner@example.com")
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("external-verifier@example.com")
        val stale =
            command(
                proposal,
                conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                verifyCurrentCompanyId = unverified.companyId,
            )

        assertThat(port.register(stale)).isEqualTo(CompanyRegistrationPersistenceOutcome.StateConflict)
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_merge_cases")).isZero()
        assertThat(count("company_registration_requests")).isZero()

        val registered =
            port.register(
                command(
                    proposal,
                    conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                    conflictProtectionDueAt = OffsetDateTime.now().plusDays(7),
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isNotEqualTo(unverified.companyId)
        assertThat(registered.registrationMode).isEqualTo(CompanyRegistrationMode.CREATED)
        assertThat(requireNotNull(registered.conflict).type.name).isEqualTo("CROSS_COMPANY")
        assertThat(registered.conflict?.decisionDueAt).isNotNull()
        assertThat(count("companies")).isEqualTo(2)
        assertThat(count("company_memberships")).isEqualTo(2)
        assertThat(count("company_merge_cases")).isEqualTo(1)
    }

    @Test
    fun `외부 REUSE 등록의 제안 알림 실패는 새 회사 소속 case까지 rollback하고 retry한다`() {
        val numberFixture = prepareNumberRegistration("rollback-source@example.com")
        val source = unverifiedPort.register(unverifiedCommand(numberFixture)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("rollback-external@example.com")
        val request =
            command(
                proposal,
                conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                conflictProtectionDueAt = OffsetDateTime.parse("2030-09-13T12:34:56.123456789+09:00"),
            )
        jdbcTemplate.execute(
            "CREATE FUNCTION test_registration_notification_failure() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''notification failed''; END'",
        )
        jdbcTemplate.execute(
            "CREATE TRIGGER test_registration_notification_failure BEFORE INSERT ON account_notifications FOR EACH ROW EXECUTE FUNCTION test_registration_notification_failure()",
        )
        try {
            assertThatThrownBy { port.register(request) }.isInstanceOf(RuntimeException::class.java)
        } finally {
            jdbcTemplate.execute("DROP TRIGGER test_registration_notification_failure ON account_notifications")
            jdbcTemplate.execute("DROP FUNCTION test_registration_notification_failure()")
        }
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_merge_cases")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT unverified_company_id FROM business_identities WHERE business_number=?",
                Long::class.java,
                BUSINESS_NUMBER,
            ),
        ).isEqualTo(source.companyId)
        val registered = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered
        val replay = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered
        assertThat(replay).isEqualTo(registered.copy(replayed = true))
        val persistedDueAt =
            jdbcTemplate.queryForObject(
                "SELECT decision_due_at FROM company_merge_cases WHERE id=?",
                OffsetDateTime::class.java,
                requireNotNull(registered.conflict).caseId,
            )
        assertThat(registered.conflict?.decisionDueAt).isEqualTo(persistedDueAt)
        assertThat(persistedDueAt).isEqualTo(OffsetDateTime.parse("2030-09-13T03:34:56.123457Z"))
        assertThat(registered.companyId).isNotEqualTo(source.companyId)
        assertThat(count("company_merge_cases")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM account_notifications WHERE type='COMPANY_MERGE_PROPOSAL_RECEIVED'",
                Int::class.java,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject("SELECT company_id FROM company_memberships WHERE id=?", Long::class.java, source.membershipId),
        ).isEqualTo(source.companyId)
        assertThat(
            jdbcTemplate.queryForObject("SELECT company_id FROM company_memberships WHERE id=?", Long::class.java, registered.membershipId),
        ).isEqualTo(registered.companyId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT proposed_at IS NOT NULL AND proposal_response_due_at=proposed_at + INTERVAL '7 days' AND review_opened_at IS NULL AND review_requested_at IS NULL FROM company_merge_cases",
                Boolean::class.java,
            ),
        ).isTrue()
    }

    @Test
    fun `외부 제안 인증자는 별도 회사에서 custom 직급과 ADMIN 최소 권한을 가진다`() {
        val numberFixture = prepareNumberRegistration("existing-custom-owner@example.com")
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("external-custom-verifier@example.com")

        val registered =
            port.register(
                command(
                    proposal,
                    representative = false,
                    positionName = "인증 담당자",
                    conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                    conflictProtectionDueAt = OffsetDateTime.now().plusDays(7),
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isNotEqualTo(unverified.companyId)
        assertThat(registered.positionName).isEqualTo("인증 담당자")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT type FROM company_positions WHERE id=?",
                String::class.java,
                registered.positionId,
            ),
        ).isEqualTo("CUSTOM")
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT permission_code FROM company_membership_permissions WHERE membership_id=? ORDER BY permission_code",
                String::class.java,
                registered.membershipId,
            ),
        ).containsExactlyInAnyOrderElementsOf(
            kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry.adminPermissions
                .map { it.name },
        )
    }

    @Test
    fun `외부 인증자가 새 회사를 선택하면 미인증 회사를 보존하고 보호 기한이 있는 교차 회사 case를 만든다`() {
        val numberFixture = prepareNumberRegistration("protected-owner@example.com")
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("new-verifier@example.com")
        val request =
            command(
                proposal,
                conflictChoice = CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED,
                conflictProtectionDueAt = OffsetDateTime.parse("2030-09-13T12:34:56.123456789+09:00"),
            )

        val registered = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered
        val replay = port.register(request) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isNotEqualTo(unverified.companyId)
        assertThat(registered.registrationMode).isEqualTo(CompanyRegistrationMode.CREATED)
        assertThat(requireNotNull(registered.conflict).sourceCompanyId).isEqualTo(unverified.companyId)
        assertThat(replay).isEqualTo(registered.copy(replayed = true))
        val persistedDueAt =
            jdbcTemplate.queryForObject(
                "SELECT decision_due_at FROM company_merge_cases WHERE id=?",
                OffsetDateTime::class.java,
                requireNotNull(registered.conflict).caseId,
            )
        assertThat(registered.conflict?.decisionDueAt).isEqualTo(persistedDueAt)
        assertThat(persistedDueAt).isEqualTo(OffsetDateTime.parse("2030-09-13T03:34:56.123457Z"))
        assertThat(count("companies")).isEqualTo(2)
        assertThat(count("company_merge_cases")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT unverified_company_id FROM business_identities WHERE business_number=?",
                Long::class.java,
                BUSINESS_NUMBER,
            ),
        ).isEqualTo(unverified.companyId)
    }

    @Test
    fun `미인증 회사 충돌에서 선택이 없으면 어떤 회사나 소속도 변경하지 않는다`() {
        val numberFixture = prepareNumberRegistration("choice-owner@example.com")
        unverifiedPort.register(unverifiedCommand(numberFixture))
        val proposal = insertAcceptedProposal("missing-choice@example.com")

        assertThat(port.register(command(proposal))).isEqualTo(CompanyRegistrationPersistenceOutcome.ConflictChoiceRequired)
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("company_merge_cases")).isZero()
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `현재 회사 인증이 회사 잠금을 기다리는 동안 관리자가 소속을 종료하면 상태 충돌로 거절한다`() {
        val owner = prepareNumberRegistration("owner-remove@example.com")
        val company = unverifiedPort.register(unverifiedCommand(owner)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("removed-member@example.com", withConnection = false)
        jdbcTemplate.update(
            """
            WITH position AS (
                INSERT INTO company_positions(company_id, type, name) VALUES (?, 'CUSTOM', '매니저')
                RETURNING id, company_id
            ), membership AS (
                INSERT INTO company_memberships(account_id, company_id, position_id, status, joined_at)
                SELECT ?, company_id, id, 'ACTIVE', now() FROM position RETURNING id
            )
            INSERT INTO company_membership_permissions(membership_id, permission_code, created_at)
            SELECT id, ?, now() FROM membership
            """.trimIndent(),
            company.companyId,
            proposal.accountId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
        )
        val request =
            command(
                proposal,
                conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                verifyCurrentCompanyId = company.companyId,
            )
        val executor = Executors.newSingleThreadExecutor()
        try {
            val registration =
                TransactionTemplate(transactionManager).execute {
                    jdbcTemplate.queryForObject("SELECT id FROM companies WHERE id=? FOR UPDATE", Long::class.java, company.companyId)
                    val pending = executor.submit<CompanyRegistrationPersistenceOutcome> { port.register(request) }
                    assertThat(waitForCompanyLockWaiter()).isTrue()
                    val removed =
                        jdbcTemplate.update(
                            """
                            UPDATE company_memberships
                            SET status='REMOVED', ended_at=now(), ended_by_account_id=?, updated_at=now(), version=version+1
                            WHERE company_id=? AND account_id=? AND status='ACTIVE'
                            """.trimIndent(),
                            owner.accountId,
                            company.companyId,
                            proposal.accountId,
                        )
                    assertThat(removed).isOne()
                    pending
                }
            assertThat(requireNotNull(registration).get(10, TimeUnit.SECONDS))
                .isEqualTo(CompanyRegistrationPersistenceOutcome.StateConflict)
        } finally {
            executor.shutdownNow()
        }
        assertThat(
            jdbcTemplate.queryForObject("SELECT verification_status FROM companies WHERE id=?", String::class.java, company.companyId),
        ).isEqualTo("UNVERIFIED")
        assertThat(versionStatus(proposal.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        assertThat(count("company_registration_requests")).isZero()
        assertThat(count("companies")).isOne()
        assertThat(count("company_merge_cases")).isZero()
    }

    private fun waitForCompanyLockWaiter(): Boolean {
        // 이 트랜잭션이 잠근 회사 행을 다른 요청이 기다리는 순간을 확인한다.
        val sql = "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))"
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            if (jdbcTemplate.queryForObject(sql, Boolean::class.java) == true) return true
            Thread.yield()
        }
        return false
    }

    @Test
    fun `문서 관리 권한이 없으면 미인증 회사와 문서를 변경하지 않는다`() {
        val numberFixture = prepareNumberRegistration("no-permission@example.com")
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        jdbcTemplate.update(
            "DELETE FROM company_membership_permissions WHERE membership_id=? AND permission_code=?",
            unverified.membershipId,
            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE.name,
        )
        val proposal =
            insertAcceptedProposal(
                "unused@example.com",
                withConnection = false,
                existingAccountId = numberFixture.accountId,
            )

        val reuse = CompanyRegistrationConflictChoice.REUSE_EXISTING
        assertThat(port.register(command(proposal, conflictChoice = reuse)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
        assertThat(port.register(command(proposal, conflictChoice = reuse, verifyCurrentCompanyId = unverified.companyId)))
            .isEqualTo(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT verification_status FROM companies WHERE id=?",
                String::class.java,
                unverified.companyId,
            ),
        ).isEqualTo("UNVERIFIED")
        assertThat(versionStatus(proposal.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        assertThat(count("company_registration_requests")).isZero()
    }

    @Test
    fun `업종 목록을 보낸 번호 등록과 목록 없이 자동 업종을 수집하는 서류 등록이 서로를 막지 않는다`() {
        val proposal = insertAcceptedProposal("document-industry@example.invalid", withConnection = false)
        val secondary = findOrInsertIndustry("4989", "지반조성ㆍ포장공사업")
        assertThat(secondary).isLessThan(proposal.primaryIndustryId)
        val connection = insertConnection(proposal.accountId, BUSINESS_NUMBER, proposal.primaryIndustryId)
        seedSingleNaraObservation(requireNotNull(connection.runId), secondary, "4989", "지반조성포장공사업")
        val number = prepareNumberRegistration("number-industry@example.invalid", OTHER_BUSINESS_NUMBER)
        val request = unverifiedCommand(number).copy(industries = CompanyRegistrationIndustries.of("4991", listOf("4989", "4991")))

        val executor = Executors.newSingleThreadExecutor()
        try {
            val registration =
                TransactionTemplate(transactionManager).execute {
                    // 기존 등록이 주력을 잡고 번호 등록이 앞선 업종을 잡은 순서에서 자동 수집을 계속한다.
                    val lockSql = "SELECT id FROM industries WHERE id=? FOR UPDATE"
                    jdbcTemplate.queryForObject(lockSql, Long::class.java, proposal.primaryIndustryId)
                    val pending = executor.submit<UnverifiedCompanyRegistrationPersistenceOutcome> { unverifiedPort.register(request) }
                    assertThat(waitForBlockedDatabaseTransactions(1)).isTrue()
                    assertThat(port.register(command(proposal))).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
                    pending
                }
            assertThat(requireNotNull(registration).get(5, TimeUnit.SECONDS))
                .isInstanceOf(UnverifiedCompanyRegistrationPersistenceOutcome.Registered::class.java)
            assertThat(count("companies")).isEqualTo(2)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `번호 등록과 문서 등록이 경합해도 같은 번호의 회사와 구성원은 하나만 남는다`() {
        val numberFixture = prepareNumberRegistration("number-document-race@example.com")
        val proposal = insertAcceptedProposal("document-race@example.com")
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val numberFuture =
                executor.submit<UnverifiedCompanyRegistrationPersistenceOutcome> {
                    ready.countDown()
                    start.await(5, TimeUnit.SECONDS)
                    unverifiedPort.register(unverifiedCommand(numberFixture))
                }
            val documentFuture =
                executor.submit<CompanyRegistrationPersistenceOutcome> {
                    ready.countDown()
                    start.await(5, TimeUnit.SECONDS)
                    port.register(command(proposal))
                }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            val numberOutcome = numberFuture.get(15, TimeUnit.SECONDS)
            val documentOutcome = documentFuture.get(15, TimeUnit.SECONDS)

            val numberSucceeded = numberOutcome is UnverifiedCompanyRegistrationPersistenceOutcome.Registered
            val documentSucceeded = documentOutcome is CompanyRegistrationPersistenceOutcome.Registered
            assertThat(listOf(numberSucceeded, documentSucceeded).count { it }).isEqualTo(1)
            if (numberSucceeded) {
                assertThat(documentOutcome).isEqualTo(CompanyRegistrationPersistenceOutcome.ConflictChoiceRequired)
            } else {
                assertThat(numberOutcome).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists)
            }
            assertThat(count("companies")).isEqualTo(1)
            assertThat(count("company_memberships")).isEqualTo(1)
            assertThat(count("company_registration_requests") + count("unverified_company_registration_requests")).isEqualTo(1)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    private fun command(
        fixture: ProposalFixture,
        idempotencyKey: UUID = UUID.randomUUID(),
        telephoneNumber: String? = "02-0000-0000",
        primaryIndustryCode: String = "4991",
        revision: Int = 1,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange? = null,
        representative: Boolean = true,
        positionName: String? = null,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
        correctionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
        conflictProtectionDueAt: OffsetDateTime? = null,
        verifyCurrentCompanyId: Long? = null,
    ): RegisterVerifiedCompanyPersistenceCommand {
        val proposalId = CompanyRegistrationProposalId(fixture.proposalId)
        val proposalRevision = CompanyRegistrationProposalRevision(revision)
        val industryCode = CompanyRegistrationPrimaryIndustryCode.of(primaryIndustryCode)
        val positionSelection =
            if (verifyCurrentCompanyId != null) {
                CompanyRegistrationPosition.KeepCurrent(verifyCurrentCompanyId)
            } else {
                CompanyRegistrationPositionSelection(
                    representative,
                    if (representative) CompanyPositionName.representative() else CompanyPositionName.custom(requireNotNull(positionName)),
                )
            }
        return RegisterVerifiedCompanyPersistenceCommand(
            fixture.accountId,
            idempotencyKey,
            digester.digestRegistration(
                proposalId,
                proposalRevision,
                fixture.documentId,
                fixture.versionId,
                telephoneNumber,
                industryCode,
                preferredBidNoticeAmountRange,
                positionSelection,
                conflictChoice,
                correctionChoice,
            ),
            proposalId,
            proposalRevision,
            fixture.documentId,
            fixture.versionId,
            telephoneNumber,
            industryCode,
            preferredBidNoticeAmountRange,
            positionSelection,
            conflictChoice,
            correctionChoice,
            conflictProtectionDueAt = conflictProtectionDueAt,
        )
    }

    private fun verifiedUseCaseCommand(
        fixture: ProposalFixture,
        manualProfile: CompanyRegistrationManualProfile? = null,
        primary: String = "4991",
        industries: List<String>? = null,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
    ): RegisterVerifiedCompanyCommand =
        RegisterVerifiedCompanyCommand(
            accountId = fixture.accountId,
            idempotencyKey = UUID.randomUUID(),
            proposalId = fixture.proposalId,
            proposalRevision = 1,
            documentId = fixture.documentId,
            versionId = fixture.versionId,
            telephoneNumber = "02-0000-0000",
            primaryIndustryCode = primary,
            industryCodes = industries,
            conflictChoice = conflictChoice,
            preferredBidNoticeAmountRange = null,
            representative = true,
            positionName = null,
            manualProfile = manualProfile,
        )

    private fun verifiedManualProfile(
        fixture: ProposalFixture,
        amountKrw: BigDecimal,
    ): CompanyRegistrationManualProfile =
        CompanyRegistrationManualProfile(
            CompanyRegistrationManualCapability(fixture.primaryIndustryId, "금속창호공사업", amountKrw, null, null),
            mapOf(ProcurementCompanyCertificationType.WOMEN_OWNED to true),
        )

    /** 문서와 current version의 deferrable 순환 FK를 생산 경로처럼 한 transaction에서 만든다. */
    private fun insertAcceptedProposal(
        email: String,
        withConnection: Boolean = true,
        existingAccountId: Long? = null,
        businessNumber: String = BUSINESS_NUMBER,
    ): ProposalFixture =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                insertAcceptedProposalInTransaction(email, withConnection, existingAccountId, businessNumber)
            },
        )

    private fun insertAcceptedProposalInTransaction(
        email: String,
        withConnection: Boolean,
        existingAccountId: Long?,
        businessNumber: String,
    ): ProposalFixture {
        val accountId = existingAccountId ?: insertAccount(email)
        val primaryIndustryId = findOrInsertIndustry("4991", "금속창호공사업")
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val ocrJobId = UUID.randomUUID()
        val ocrResultId = UUID.randomUUID()
        val verificationJobId = UUID.randomUUID()
        val proposalId = UUID.randomUUID()
        val quarantineKey = "quarantine/company-documents/2020/08/$documentId/$versionId"
        val managedKey = "managed/company-documents/2020/08/$documentId/$versionId"
        jdbcTemplate.update(
            """
            INSERT INTO company_documents
                (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
            VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
            """.trimIndent(),
            documentId,
            accountId,
            versionId,
            BASE_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256,
                 storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                 upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                 storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                 quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                 source_cleanup_pending, created_at, updated_at)
            VALUES (?, ?, 1, ?, ?, 'COMPANY_CONFIRMATION_REQUIRED', 'document.pdf', 'application/pdf', 1024, ?,
                    'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                    'managed-version', 'AES256', ?, ?, 'private-bucket', ?, 'source-version', TRUE, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            BASE_TIME,
            BASE_TIME.plusMinutes(10),
            BASE_TIME.plusMinutes(30),
            BASE_TIME.plusSeconds(20),
            BASE_TIME.plusSeconds(20),
            quarantineKey,
            BASE_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_ocr_jobs
                (id, version_id, sha256, processing_generation, status, attempt_count,
                 last_attempt_started_at, engine, engine_version, model_version,
                 result_digest, processed_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, 'paddleocr', '3.2.0', 'PP-OCRv5',
                    ?, ?, ?, ?)
            """.trimIndent(),
            ocrJobId,
            versionId,
            SHA256,
            RESULT_TIME.minusSeconds(10),
            OCR_RESULT_DIGEST,
            RESULT_TIME.minusSeconds(9),
            BASE_TIME.plusSeconds(21),
            RESULT_TIME.minusSeconds(9),
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256,
                 business_number_normalized, business_number_confidence,
                 company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                 representative_name_normalized, representative_name_confidence,
                 opening_date_normalized, opening_date_confidence,
                 business_address_raw, business_address_normalized,
                 business_address_confidence, business_address_provenance,
                 detected_content_type, page_count, engine, engine_version, model_version,
                 duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 0.9800,
                    '(주)테스트건설', '(주)테스트건설', 0.9700, 'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                    '테스트대표', 0.9700, '20200101', 0.9600,
                    '서울특별시 강남구', '서울특별시 강남구', 0.9700,
                    'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5', 7312, ?, ?, ?, ?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            businessNumber,
            OCR_RESULT_DIGEST,
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
            RESULT_TIME.minusSeconds(9),
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_verification_jobs
                (id, version_id, ocr_result_id, verification_generation, status, attempt_count,
                 last_attempt_started_at, result_digest, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            verificationJobId,
            versionId,
            ocrResultId,
            RESULT_TIME.minusSeconds(2),
            VERIFICATION_RESULT_DIGEST,
            RESULT_TIME,
            RESULT_TIME.minusSeconds(3),
            RESULT_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_verification_results
                (id, verification_job_id, version_id, ocr_result_id, outcome, result_digest,
                 nts_authenticity_status, nts_authenticity_code, nts_authenticity_checked_at,
                 nts_business_status, nts_business_status_code, nts_business_status_checked_at,
                 nara_lookup_status, nara_checked_at, proposed_company_name, proposed_representative_name,
                 proposed_phone_number, proposed_base_address, proposed_detail_address,
                 primary_industry_id, primary_nara_industry_code, primary_source_industry_name,
                 primary_resolved_industry_name, proposal_source, proposal_revision,
                 verified_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, 'ACCEPTED', ?, 'MATCHED', '01', ?, 'ACTIVE', '01', ?,
                    'REGISTERED', ?, '(주)테스트건설', '테스트대표', '02-0000-0000',
                    '서울특별시 테스트구', NULL, ?, '4991', '금속창호공사업', '금속창호공사업',
                    'NARA', 1, ?, ?, ?)
            """.trimIndent(),
            proposalId,
            verificationJobId,
            versionId,
            ocrResultId,
            VERIFICATION_RESULT_DIGEST,
            RESULT_TIME.minusSeconds(2),
            RESULT_TIME.minusSeconds(1),
            RESULT_TIME.minusSeconds(1),
            primaryIndustryId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        val fixture = ProposalFixture(accountId, documentId, versionId, proposalId, primaryIndustryId)
        if (withConnection) insertConnection(accountId, businessNumber, primaryIndustryId)
        return fixture
    }

    @Test
    fun `등록은 competing active run만 취소하고 uploader와 completed competing run은 보존한다`() {
        val fixture = insertAcceptedProposal("run-preservation@example.com", withConnection = false)
        val uploader = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val pendingCompetitor =
            insertConnection(insertAccount("pending-competitor@example.com"), BUSINESS_NUMBER, fixture.primaryIndustryId)
        val completedCompetitor =
            insertConnection(insertAccount("completed-competitor@example.com"), BUSINESS_NUMBER, fixture.primaryIndustryId)
        makeRunPending(requireNotNull(pendingCompetitor.runId))

        assertThat(port.register(command(fixture))).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)

        assertThat(runStatus(requireNotNull(uploader.runId))).isEqualTo("COMPLETED")
        assertThat(runStatus(requireNotNull(pendingCompetitor.runId))).isEqualTo("CANCELLED")
        assertThat(runStatus(requireNotNull(completedCompetitor.runId))).isEqualTo("COMPLETED")
        assertThat(connectionStatus(pendingCompetitor.connectionId)).isEqualTo("CLEARED")
        assertThat(connectionStatus(completedCompetitor.connectionId)).isEqualTo("CLEARED")
    }

    private fun seedNaraObservations(
        runId: UUID,
        primaryIndustryId: Long,
        secondaryIndustryId: Long,
        representativeIndustryId: Long = primaryIndustryId,
    ) {
        val stepId = stepId(runId, "NARA_REGISTERED_INDUSTRIES")
        listOf(
            NaraObservationSeed(
                1,
                "4991",
                "금속창호공사업",
                representativeIndustryId == primaryIndustryId,
                "RESOLVED",
                primaryIndustryId,
            ),
            NaraObservationSeed(
                2,
                "1440",
                "토공사업",
                representativeIndustryId == secondaryIndustryId,
                "RESOLVED",
                secondaryIndustryId,
            ),
            NaraObservationSeed(3, "9999", "확인불가업종", false, "UNMAPPED", null),
        ).forEach { seed ->
            jdbcTemplate.update(
                """
                INSERT INTO company_industry_observations
                    (run_id, step_id, registration_order, raw_industry_code, raw_industry_name,
                     representative, normalized_source_name, resolution_status, resolution_kind,
                     matched_industry_id, observed_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                runId,
                stepId,
                seed.order,
                seed.code,
                seed.name,
                seed.representative,
                seed.name,
                seed.status,
                if (seed.status == "RESOLVED") "CURRENT_CODE" else null,
                seed.industryId,
                RESULT_TIME,
                RESULT_TIME,
            )
        }
        jdbcTemplate.update(
            "UPDATE company_profile_enrichment_steps SET status='SUCCESS' WHERE id=?",
            stepId,
        )
    }

    private fun seedSingleNaraObservation(
        runId: UUID,
        industryId: Long,
        industryCode: String,
        industryName: String,
    ) {
        val stepId = stepId(runId, "NARA_REGISTERED_INDUSTRIES")
        jdbcTemplate.update(
            """
            INSERT INTO company_industry_observations
                (run_id, step_id, registration_order, raw_industry_code, raw_industry_name,
                 representative, normalized_source_name, resolution_status, resolution_kind,
                 matched_industry_id, observed_at, created_at)
            VALUES (?, ?, 1, ?, ?, TRUE, ?, 'RESOLVED', 'CURRENT_CODE', ?, ?, ?)
            """.trimIndent(),
            runId,
            stepId,
            industryCode,
            industryName,
            industryName,
            industryId,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "UPDATE company_profile_enrichment_steps SET status='SUCCESS' WHERE id=?",
            stepId,
        )
    }

    private fun seedReportSnapshot(
        runId: UUID,
        industryId: Long,
        businessNumber: String = BUSINESS_NUMBER,
    ): UUID {
        val snapshotId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO procurement_company_report_snapshots
                (id, source, report_name, snapshot_date, original_filename, content_sha256, status,
                 total_row_count, success_row_count, failure_row_count, duplicate_row_count, company_count,
                 uploaded_at, processing_started_at, processed_at, created_at, updated_at)
            VALUES (?, 'G2B_REPORT', ?, ?, 'synthetic-signup.tsv', ?, 'PROCESSED',
                    1, 1, 0, 0, 1, ?, ?, ?, ?, ?)
            """.trimIndent(),
            snapshotId,
            "UI-ADOAAA-010R-${snapshotId.toString().take(8)}",
            LocalDate.of(2026, 8, 13),
            snapshotId.toString().replace("-", "").repeat(2),
            RESULT_TIME.minusSeconds(2),
            RESULT_TIME.minusSeconds(1),
            RESULT_TIME,
            RESULT_TIME.minusSeconds(2),
            RESULT_TIME,
        )
        val reportCompanyId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO procurement_company_report_companies(snapshot_id, business_number, created_at)
                    VALUES (?, ?, ?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    snapshotId,
                    businessNumber,
                    RESULT_TIME,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO procurement_company_capability_observations
                (report_company_id, source_row_number, row_fingerprint, raw_industry_name,
                 normalized_source_name, raw_amount_text, amount_krw, raw_representative_license,
                 representative_license, mapping_status, target_industry_id, created_at)
            VALUES (?, 1, ?, '토공사업', '토공사업', '1,000', 1000, 'N', FALSE,
                    'CURRENT_CODE', ?, ?)
            """.trimIndent(),
            reportCompanyId,
            "c".repeat(64),
            industryId,
            RESULT_TIME,
        )
        listOf("WOMEN_OWNED" to "YES", "DISABLED_OWNED" to "NO", "SOCIAL_ENTERPRISE" to "UNKNOWN")
            .forEach { (type, status) ->
                jdbcTemplate.update(
                    """
                    INSERT INTO procurement_company_certification_observations
                        (report_company_id, source_row_number, certification_type, raw_value,
                         normalized_status, created_at)
                    VALUES (?, 1, ?, '', ?, ?)
                    """.trimIndent(),
                    reportCompanyId,
                    type,
                    status,
                    RESULT_TIME,
                )
            }
        jdbcTemplate.update(
            "UPDATE company_profile_enrichment_steps SET status='SUCCESS', report_snapshot_id=? WHERE id=?",
            snapshotId,
            stepId(runId, "G2B_CAPABILITY_REPORT"),
        )
        return snapshotId
    }

    private fun seedReusedPerformanceObservation(currentRunId: UUID): UUID {
        val sourceAccountId = insertAccount("performance-source-${UUID.randomUUID()}@example.com")
        val sourceConnection = insertConnection(sourceAccountId, BUSINESS_NUMBER, findOrInsertIndustry("4991", "금속창호공사업"))
        jdbcTemplate.update(
            """
            UPDATE account_business_connections
            SET status='CLEARED', cleared_at=?, clear_reason='USER_DISCONNECTED', updated_at=?
            WHERE id=?
            """.trimIndent(),
            RESULT_TIME,
            RESULT_TIME,
            sourceConnection.connectionId,
        )
        jdbcTemplate.update(
            "DELETE FROM account_business_connection_filter_contexts WHERE connection_id=?",
            sourceConnection.connectionId,
        )
        val sourceRunId = requireNotNull(sourceConnection.runId)
        val sourceStepId = stepId(sourceRunId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
        val observationId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id, run_id, step_id, basis_year, period_type, period_start, period_end,
                 link_system_name, construction_contract_count, construction_contract_amount,
                 observed_at, created_at)
            VALUES (?, ?, ?, 2025, 'COMPLETED_YEAR', DATE '2025-01-01', DATE '2025-12-31',
                    'synthetic-system', 2, 1000, ?, ?)
            """.trimIndent(),
            observationId,
            sourceRunId,
            sourceStepId,
            RESULT_TIME,
            RESULT_TIME,
        )
        insertPerformanceResult(sourceRunId, sourceStepId, observationId, "FRESH")
        val currentStepId = stepId(currentRunId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
        insertPerformanceResult(currentRunId, currentStepId, observationId, "REUSED_COMPLETED_YEAR")
        jdbcTemplate.update("UPDATE company_profile_enrichment_steps SET status='SUCCESS' WHERE id=?", currentStepId)
        return observationId
    }

    private fun insertPerformanceResult(
        runId: UUID,
        stepId: UUID,
        observationId: UUID,
        acquisitionMode: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO company_procurement_performance_period_results
                (id, run_id, step_id, period_ordinal, basis_year, period_type, period_start, period_end,
                 status, last_attempt_no, acquisition_mode, resolved_observation_id,
                 resolved_at, version, created_at, updated_at)
            VALUES (?, ?, ?, 1, 2025, 'COMPLETED_YEAR', DATE '2025-01-01', DATE '2025-12-31',
                    'SUCCESS', 1, ?, ?, ?, 1, ?, ?)
            """.trimIndent(),
            UUID.randomUUID(),
            runId,
            stepId,
            acquisitionMode,
            observationId,
            RESULT_TIME,
            BASE_TIME,
            RESULT_TIME,
        )
    }

    private fun stepId(
        runId: UUID,
        stepType: String,
    ): UUID =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM company_profile_enrichment_steps WHERE run_id=? AND step_type=?",
                UUID::class.java,
                runId,
                stepType,
            ),
        )

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertLegacyCompany(businessNumber: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO companies
                    (type, company_name, business_number, representative_name, verification_status,
                     created_at, updated_at)
                VALUES ('CONSTRUCTION', '기존 소유 회사', ?, '기존 대표', 'LEGACY', ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
                BASE_TIME,
                BASE_TIME,
            ),
        )

    private fun insertIndustry(
        code: String,
        name: String,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, TRUE) RETURNING id",
                Long::class.java,
                code,
                name,
            ),
        )

    private fun findOrInsertIndustry(
        code: String,
        name: String,
    ): Long =
        jdbcTemplate
            .queryForList(
                "SELECT id FROM industries WHERE code = ? AND deleted_at IS NULL ORDER BY id",
                Long::class.java,
                code,
            ).singleOrNull() ?: insertIndustry(code, name)

    private fun insertConnection(
        accountId: Long,
        businessNumber: String,
        industryId: Long,
        withProfileRun: Boolean = true,
        withLegacyJob: Boolean = false,
    ): ConnectionFixture {
        val connectionId = UUID.randomUUID()
        val jobId = if (withLegacyJob) UUID.randomUUID() else null
        jdbcTemplate.update(
            """
            INSERT INTO business_identities (business_number, status, created_at, updated_at)
            VALUES (?, 'UNVERIFIED', ?, ?)
            ON CONFLICT (business_number) DO NOTHING
            """.trimIndent(),
            businessNumber,
            BASE_TIME,
            BASE_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connections
                (id, account_id, business_number, status, source, connected_at, created_at, updated_at)
            VALUES (?, ?, ?, 'ACTIVE', 'NUMBER_ONLY', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            accountId,
            businessNumber,
            BASE_TIME,
            BASE_TIME,
            BASE_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_requests
                (account_id, idempotency_key, business_number, request_digest, connection_id, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            accountId,
            UUID.randomUUID(),
            businessNumber,
            "a".repeat(64),
            connectionId,
            BASE_TIME,
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_filter_contexts
                (connection_id, primary_industry_id, source_industry_code, source_industry_name,
                 enriched_at, created_at, updated_at)
            VALUES (?, ?, '4991', '금속창호공사업', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            industryId,
            BASE_TIME,
            BASE_TIME,
            BASE_TIME,
        )
        val runId = if (withProfileRun) insertCompletedSignupRun(accountId, connectionId) else null
        if (jobId != null) {
            jdbcTemplate.update(
                """
                INSERT INTO account_business_connection_enrichment_jobs
                    (id, connection_id, status, attempt_count, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, 'PENDING', 0, ?, ?, ?)
                """.trimIndent(),
                jobId,
                connectionId,
                BASE_TIME,
                BASE_TIME,
                BASE_TIME,
            )
        }
        return ConnectionFixture(connectionId, jobId, runId)
    }

    private fun prepareNumberRegistration(
        email: String,
        businessNumber: String = BUSINESS_NUMBER,
    ): NumberRegistrationFixture {
        val accountId = insertAccount(email)
        val primaryIndustryId = findOrInsertIndustry("4991", "금속창호공사업")
        val connection = insertConnection(accountId, businessNumber, primaryIndustryId)
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_company_profiles
                (connection_id, lookup_status, company_name, observed_at, created_at, updated_at)
            VALUES (?, 'REGISTERED', '미인증 회사', ?, ?, ?)
            """.trimIndent(),
            connection.connectionId,
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(1),
        )
        return NumberRegistrationFixture(accountId, primaryIndustryId, connection)
    }

    private fun prepareCorrectionRegistration(email: String): CorrectionRegistrationFixture {
        val numberFixture = prepareNumberRegistration(email)
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal =
            insertAcceptedProposal(
                "unused-${UUID.randomUUID()}@example.com",
                withConnection = false,
                existingAccountId = numberFixture.accountId,
                businessNumber = OTHER_BUSINESS_NUMBER,
            )
        val targetConnection =
            insertConnection(
                numberFixture.accountId,
                OTHER_BUSINESS_NUMBER,
                numberFixture.primaryIndustryId,
            )
        return CorrectionRegistrationFixture(
            proposal = proposal,
            companyId = unverified.companyId,
            membershipId = unverified.membershipId,
            positionId = unverified.positionId,
            oldConnectionId = numberFixture.connection.connectionId,
            oldRunId = requireNotNull(numberFixture.connection.runId),
            targetConnectionId = targetConnection.connectionId,
            targetRunId = requireNotNull(targetConnection.runId),
        )
    }

    private fun prepareDocumentOnlyCorrectionRegistration(email: String): DocumentOnlyCorrectionRegistrationFixture {
        val numberFixture = prepareNumberRegistration(email)
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal =
            insertAcceptedProposal(
                "unused-${UUID.randomUUID()}@example.com",
                withConnection = false,
                existingAccountId = numberFixture.accountId,
                businessNumber = OTHER_BUSINESS_NUMBER,
            )
        return DocumentOnlyCorrectionRegistrationFixture(
            proposal = proposal,
            companyId = unverified.companyId,
            membershipId = unverified.membershipId,
            positionId = unverified.positionId,
            oldConnectionId = numberFixture.connection.connectionId,
        )
    }

    private fun seedCorrectionRollbackState(fixture: CorrectionRegistrationFixture): CorrectionRollbackState {
        val companyId = fixture.companyId
        val industryId = fixture.proposal.primaryIndustryId
        val industryStepId = stepId(fixture.oldRunId, "NARA_REGISTERED_INDUSTRIES")
        val industryObservationId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO company_industry_observations
                        (run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,
                         normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at)
                    VALUES (?,?,1,'4991','기존자동업종',TRUE,'기존자동업종','RESOLVED','CURRENT_CODE',?,?,?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    fixture.oldRunId,
                    industryStepId,
                    industryId,
                    RESULT_TIME,
                    RESULT_TIME,
                ),
            )
        val companyIndustryId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO company_industries
                        (company_id,industry_id,is_primary,value_source,source_run_id,source_step_id,
                         source_observation_id,version,confirmed_at,created_at,updated_at)
                    VALUES (?,?,TRUE,'AUTO_INITIAL',?,?,?,1,?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    industryId,
                    fixture.oldRunId,
                    industryStepId,
                    industryObservationId,
                    RESULT_TIME,
                    RESULT_TIME,
                    RESULT_TIME,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active," +
                "after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id," +
                "source_observation_id,valid_from,created_at) VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,TRUE,1," +
                "'AUTO_INITIAL',?,?,?,?,?)",
            companyIndustryId,
            companyId,
            industryId,
            fixture.oldRunId,
            industryStepId,
            industryObservationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_industry_provenances(company_industry_id,company_id,source_run_id,source_step_id," +
                "source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?,?)",
            companyIndustryId,
            companyId,
            fixture.oldRunId,
            industryStepId,
            industryObservationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_industry_representative_states(company_id,representative_status," +
                "selected_company_industry_id,version,value_source,source_run_id,source_step_id,source_observation_id," +
                "confirmed_at,created_at,updated_at) VALUES (?,'SELECTED',?,1,'AUTO_INITIAL',?,?,?,?,?,?)",
            companyId,
            companyIndustryId,
            fixture.oldRunId,
            industryStepId,
            industryObservationId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_industry_representative_history(company_id,action,after_status," +
                "after_selected_company_industry_id,resulting_version,value_source,source_run_id,source_step_id," +
                "source_observation_id,valid_from,created_at) VALUES (?,'INITIAL','SELECTED',?,1,'AUTO_INITIAL',?,?,?,?,?)",
            companyId,
            companyIndustryId,
            fixture.oldRunId,
            industryStepId,
            industryObservationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_industry_projection_states(company_id,source,last_run_id,last_step_id,observed_at," +
                "version,created_at,updated_at) VALUES (?,'NARA_REGISTERED_INDUSTRIES',?,?,?,1,?,?)",
            companyId,
            fixture.oldRunId,
            industryStepId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )

        val snapshotId = seedReportSnapshot(fixture.oldRunId, industryId, BUSINESS_NUMBER)
        val capabilityObservationId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    SELECT observation.id
                    FROM procurement_company_capability_observations observation
                    JOIN procurement_company_report_companies report_company ON report_company.id=observation.report_company_id
                    WHERE report_company.snapshot_id=?
                    """.trimIndent(),
                    Long::class.java,
                    snapshotId,
                ),
            )
        val certificationObservationId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    SELECT observation.id
                    FROM procurement_company_certification_observations observation
                    JOIN procurement_company_report_companies report_company ON report_company.id=observation.report_company_id
                    WHERE report_company.snapshot_id=? AND observation.certification_type='WOMEN_OWNED'
                    """.trimIndent(),
                    Long::class.java,
                    snapshotId,
                ),
            )
        val capabilityId = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id," +
                "normalized_source_name,assessment_subject_name,amount_krw,representative_license,source_snapshot_date," +
                "value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_at,created_at,updated_at) " +
                "VALUES (?,?,?,'기존 자동','기존 자동',100,TRUE,DATE '2026-08-13','AUTO_INITIAL',?,?,1,TRUE,?,?,?)",
            capabilityId,
            companyId,
            industryId,
            snapshotId,
            capabilityObservationId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        val capabilityHistoryId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id," +
                        "display_industry_id,normalized_source_name,action,after_amount_krw,after_representative_license," +
                        "resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) " +
                        "VALUES (?,?,?,'기존 자동','ADD',100,TRUE,1,'AUTO_INITIAL',?,?,?,?) RETURNING id",
                    Long::class.java,
                    capabilityId,
                    companyId,
                    industryId,
                    snapshotId,
                    capabilityObservationId,
                    RESULT_TIME,
                    RESULT_TIME,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO company_construction_capability_provenances(capability_entry_id,capability_history_id," +
                "source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            capabilityId,
            capabilityHistoryId,
            snapshotId,
            capabilityObservationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        val certificationId = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status," +
                "value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active," +
                "confirmed_at,created_at,updated_at) VALUES (?,?,'WOMEN_OWNED','YES','AUTO_INITIAL',?,?," +
                "DATE '2026-08-13',1,TRUE,?,?,?)",
            certificationId,
            companyId,
            snapshotId,
            certificationObservationId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        val certificationHistoryId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO company_public_certification_value_history(certification_value_id,company_id," +
                        "certification_type,action,after_status,resulting_version,value_source,source_snapshot_id," +
                        "source_observation_id,valid_from,created_at) VALUES (?,?,'WOMEN_OWNED','ADD','YES',1," +
                        "'AUTO_INITIAL',?,?,?,?) RETURNING id",
                    Long::class.java,
                    certificationId,
                    companyId,
                    snapshotId,
                    certificationObservationId,
                    RESULT_TIME,
                    RESULT_TIME,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id," +
                "source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            certificationId,
            certificationHistoryId,
            snapshotId,
            certificationObservationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_profile_report_projection_states(company_id,source,last_snapshot_id,last_snapshot_date," +
                "last_snapshot_processed_at,version,created_at,updated_at) VALUES (?,'G2B_REPORT',?,DATE '2026-08-13',?,1,?,?)",
            companyId,
            snapshotId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )

        val currentPerformanceId = seedReusedPerformanceObservation(fixture.oldRunId)
        jdbcTemplate.update(
            "UPDATE company_procurement_performance_observations SET company_id=? WHERE id=?",
            companyId,
            currentPerformanceId,
        )
        val proposalId = UUID.randomUUID()
        val proposalItemId = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_snapshot_id,status,version," +
                "detected_at,created_at,updated_at) VALUES (?,?,'G2B_REPORT',?,'PENDING',1,?,?,?)",
            proposalId,
            companyId,
            snapshotId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "display_industry_id,normalized_source_name,after_amount_krw,expected_target_version,status,version," +
                "created_at,updated_at) VALUES (?,?,?,'CAPABILITY_AMOUNT','ADD',?,?,'기존 자동',100,0,'PENDING',1,?,?)",
            proposalItemId,
            proposalId,
            companyId,
            "b".repeat(64),
            industryId,
            RESULT_TIME,
            RESULT_TIME,
        )
        val adminRunId = UUID.randomUUID()
        jdbcTemplate.update(
            "INSERT INTO company_profile_enrichment_runs(id,company_id,requested_by_account_id,trigger_type,status," +
                "total_steps,completed_steps,started_at,created_at,updated_at) VALUES (?,?,?,'ADMIN_REFRESH','RUNNING'," +
                "3,1,?,?,?)",
            adminRunId,
            companyId,
            fixture.proposal.accountId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
        )
        listOf("SUCCESS", "PENDING", "PROCESSING").forEachIndexed { index, status ->
            jdbcTemplate.update(
                if (status == "SUCCESS") {
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count," +
                        "last_attempt_started_at,completed_at,created_at,updated_at) VALUES (?,?,?,? ,1,?,?,?,?)"
                } else if (status == "PENDING") {
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count,next_attempt_at," +
                        "created_at,updated_at) VALUES (?,?,?,? ,0,?,?,?)"
                } else {
                    "INSERT INTO company_profile_enrichment_steps(id,run_id,step_type,status,attempt_count," +
                        "lease_owner,lease_until,last_attempt_started_at,created_at,updated_at) " +
                        "VALUES (?,?,?,? ,1,?,?,?,?,?)"
                },
                *when (status) {
                    "SUCCESS" ->
                        arrayOf(
                            UUID.randomUUID(),
                            adminRunId,
                            ENRICHMENT_STEP_TYPES[index],
                            status,
                            RESULT_TIME,
                            RESULT_TIME,
                            RESULT_TIME,
                            RESULT_TIME,
                        )
                    "PENDING" ->
                        arrayOf(
                            UUID.randomUUID(),
                            adminRunId,
                            ENRICHMENT_STEP_TYPES[index],
                            status,
                            RESULT_TIME,
                            RESULT_TIME,
                            RESULT_TIME,
                        )
                    else ->
                        arrayOf(
                            UUID.randomUUID(),
                            adminRunId,
                            ENRICHMENT_STEP_TYPES[index],
                            status,
                            UUID.randomUUID(),
                            RESULT_TIME.plusMinutes(1),
                            RESULT_TIME,
                            RESULT_TIME,
                            RESULT_TIME,
                        )
                },
            )
        }
        return CorrectionRollbackState(
            companyIndustryId,
            capabilityId,
            certificationId,
            currentPerformanceId,
            proposalId,
            proposalItemId,
            adminRunId,
            snapshotId,
        )
    }

    private fun assertCorrectionRollbackState(state: CorrectionRollbackState) {
        assertThat(jdbcTemplate.queryForMap("SELECT deleted_at,version FROM company_industries WHERE id=?", state.companyIndustryId))
            .containsEntry("deleted_at", null)
            .containsEntry("version", 1L)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT representative_status,selected_company_industry_id,version " +
                    "FROM company_industry_representative_states WHERE selected_company_industry_id=?",
                state.companyIndustryId,
            ),
        ).containsEntry("representative_status", "SELECTED")
            .containsEntry("selected_company_industry_id", state.companyIndustryId)
            .containsEntry("version", 1L)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT is_active,version FROM company_construction_capability_entries WHERE id=?",
                state.capabilityId,
            ),
        ).containsEntry("is_active", true)
            .containsEntry("version", 1L)
        assertThat(
            jdbcTemplate.queryForMap("SELECT is_active,version FROM company_public_certification_values WHERE id=?", state.certificationId),
        ).containsEntry("is_active", true)
            .containsEntry("version", 1L)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT company_id,detached_at FROM company_procurement_performance_observations WHERE id=?",
                state.performanceId,
            ),
        ).containsEntry(
            "company_id",
            jdbcTemplate.queryForObject(
                "SELECT company_id FROM company_industries WHERE id=?",
                Long::class.java,
                state.companyIndustryId,
            ),
        ).containsEntry("detached_at", null)
        assertThat(jdbcTemplate.queryForMap("SELECT status,version FROM company_profile_change_proposals WHERE id=?", state.proposalId))
            .containsEntry("status", "PENDING")
            .containsEntry("version", 1L)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status,version,invalidation_reason,invalidated_at FROM company_profile_change_proposal_items WHERE id=?",
                state.proposalItemId,
            ),
        ).containsEntry("status", "PENDING")
            .containsEntry("version", 1L)
            .containsEntry("invalidation_reason", null)
            .containsEntry("invalidated_at", null)
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status,completed_steps,completed_at FROM company_profile_enrichment_runs WHERE id=?",
                state.adminRunId,
            ),
        ).containsEntry("status", "RUNNING")
            .containsEntry("completed_steps", 1)
            .containsEntry("completed_at", null)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT status FROM company_profile_enrichment_steps WHERE run_id=? ORDER BY step_type",
                String::class.java,
                state.adminRunId,
            ),
        ).containsExactlyInAnyOrder("SUCCESS", "PENDING", "PROCESSING")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_projection_states WHERE last_run_id=?",
                Long::class.java,
                state.adminRunId,
            ),
        ).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_industry_projection_states " +
                    "WHERE company_id=(SELECT company_id FROM company_industries WHERE id=?)",
                Long::class.java,
                state.companyIndustryId,
            ),
        ).isEqualTo(1L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_snapshot_id FROM company_profile_report_projection_states " +
                    "WHERE company_id=(SELECT company_id FROM company_industries WHERE id=?)",
                UUID::class.java,
                state.companyIndustryId,
            ),
        ).isEqualTo(state.snapshotId)
    }

    private fun insertCorrectionMergeHistory(fixture: CorrectionRegistrationFixture) {
        jdbcTemplate.update(
            """
            INSERT INTO company_merge_cases
                (business_number, type, status, verified_company_id, source_company_id,
                 initiated_by_account_id, initiator_membership_id, revision,
                 review_requested_by_account_id, review_requested_by_membership_id,
                 review_requested_at, manual_settings_decision, created_at, updated_at)
            SELECT ?, 'IN_PLACE_MEMBER_REVIEW', 'REVIEW_PENDING', ?, ?, m.account_id, m.id, 1,
                   m.account_id, m.id, ?, 'NOT_APPLICABLE', ?, ?
            FROM company_memberships m
            WHERE m.id=?
            """.trimIndent(),
            BUSINESS_NUMBER,
            fixture.companyId,
            fixture.companyId,
            RESULT_TIME,
            RESULT_TIME,
            RESULT_TIME,
            fixture.membershipId,
        )
    }

    private fun assertCorrectionNotStarted(fixture: CorrectionRegistrationFixture) {
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT business_number, verification_status FROM companies WHERE id=?",
                fixture.companyId,
            ),
        ).containsEntry("business_number", BUSINESS_NUMBER)
            .containsEntry("verification_status", "UNVERIFIED")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT unverified_company_id FROM business_identities WHERE business_number=?",
                Long::class.java,
                BUSINESS_NUMBER,
            ),
        ).isEqualTo(fixture.companyId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT unverified_company_id FROM business_identities WHERE business_number=?",
                Long::class.java,
                OTHER_BUSINESS_NUMBER,
            ),
        ).isNull()
        assertThat(versionStatus(fixture.proposal.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        assertThat(count("company_registration_requests")).isZero()
    }

    private fun prepareAdminPerformanceClaim(fixture: DocumentOnlyCorrectionRegistrationFixture): CompanyProfileEnrichmentStepClaim {
        val run =
            createAdminRefreshRun.create(
                CreateCompanyProfileAdminRefreshRunCommand(
                    fixture.proposal.accountId,
                    fixture.companyId,
                    UUID.randomUUID(),
                ),
            )
        repeat(2) {
            val claim = requireNotNull(completeEnrichmentStep.claimNext(UUID.randomUUID()))
            assertThat(claim.runId).isEqualTo(run.id)
            assertThat(
                completeEnrichmentStep.completeWithResult(
                    claim,
                    CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.NO_DATA),
                ),
            ).isInstanceOf(CompanyProfileEnrichmentStepCommitResult.Applied::class.java)
        }
        return requireNotNull(completeEnrichmentStep.claimNext(UUID.randomUUID())).also { claim ->
            assertThat(claim.runId).isEqualTo(run.id)
        }
    }

    private fun insertReusableCompanyPerformanceObservation(fixture: DocumentOnlyCorrectionRegistrationFixture): UUID {
        val sourceAccountId = insertAccount("performance-lock-source-${UUID.randomUUID()}@example.com")
        val sourceConnection = insertConnection(sourceAccountId, BUSINESS_NUMBER, findOrInsertIndustry("4991", "금속창호공사업"))
        jdbcTemplate.update(
            "UPDATE account_business_connections SET status='CLEARED',cleared_at=?,clear_reason='USER_DISCONNECTED'," +
                "updated_at=? WHERE id=?",
            RESULT_TIME,
            RESULT_TIME,
            sourceConnection.connectionId,
        )
        jdbcTemplate.update("DELETE FROM account_business_connection_filter_contexts WHERE connection_id=?", sourceConnection.connectionId)
        val sourceRunId = requireNotNull(sourceConnection.runId)
        val sourceStepId = stepId(sourceRunId, "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE")
        val observationId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO company_procurement_performance_observations
                (id,company_id,run_id,step_id,basis_year,period_type,period_start,period_end,
                 link_system_name,construction_contract_count,construction_contract_amount,observed_at,created_at)
            VALUES (?,?,?,?,2025,'COMPLETED_YEAR',DATE '2025-01-01',DATE '2025-12-31',
                    'synthetic-system',2,1000,?,?)
            """.trimIndent(),
            observationId,
            fixture.companyId,
            sourceRunId,
            sourceStepId,
            RESULT_TIME,
            RESULT_TIME,
        )
        insertPerformanceResult(sourceRunId, sourceStepId, observationId, "FRESH")
        jdbcTemplate.update("UPDATE company_profile_enrichment_steps SET status='SUCCESS' WHERE id=?", sourceStepId)
        return observationId
    }

    private fun registerCorrection(fixture: DocumentOnlyCorrectionRegistrationFixture): CompanyRegistrationPersistenceOutcome =
        port.register(
            command(
                fixture.proposal,
                correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
            ),
        )

    private fun assertCancelledAdminPerformanceRun(runId: UUID) {
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT status,completed_steps FROM company_profile_enrichment_runs WHERE id=?",
                runId,
            ),
        ).containsEntry("status", "CANCELLED")
            .containsEntry("completed_steps", 3)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT status FROM company_profile_enrichment_steps WHERE run_id=? ORDER BY step_type",
                String::class.java,
                runId,
            ),
        ).containsExactlyInAnyOrder("NO_DATA", "NO_DATA", "CANCELLED")
    }

    private fun assertNoCurrentPerformance(companyId: Long) {
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM company_procurement_performance_observations WHERE company_id=? AND detached_at IS NULL",
                Long::class.java,
                companyId,
            ),
        ).isZero()
    }

    private fun waitForDatabaseLock(): Boolean {
        repeat(250) {
            val waiting =
                requireNotNull(
                    jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM pg_locks WHERE granted=FALSE",
                        Long::class.java,
                    ),
                )
            if (waiting > 0L) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun waitForBlockedDatabaseTransactions(expectedCount: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            val waiting =
                requireNotNull(
                    jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM pg_locks WHERE granted=FALSE",
                        Long::class.java,
                    ),
                )
            if (waiting >= expectedCount) return true
            Thread.yield()
        }
        return false
    }

    private fun seedAutomaticIndustryForRun(
        companyId: Long,
        runId: UUID,
        industryId: Long,
    ): Long {
        val stepId = stepId(runId, "NARA_REGISTERED_INDUSTRIES")
        val observationId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO company_industry_observations
                        (run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,
                         normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at)
                    VALUES (?,?,1,'1440','기존 자동 업종',TRUE,'기존자동업종','RESOLVED','CURRENT_CODE',?,?,?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    stepId,
                    industryId,
                    RESULT_TIME,
                    RESULT_TIME,
                ),
            )
        val membershipId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO company_industries
                        (company_id,industry_id,is_primary,value_source,source_run_id,source_step_id,
                         source_observation_id,version,confirmed_at,created_at,updated_at)
                    VALUES (?,?,TRUE,'AUTO_INITIAL',?,?,?,1,?,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    industryId,
                    runId,
                    stepId,
                    observationId,
                    RESULT_TIME,
                    RESULT_TIME,
                    RESULT_TIME,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO company_industry_history(company_industry_id,company_id,industry_id,action,before_active," +
                "after_active,before_primary,after_primary,resulting_version,value_source,source_run_id,source_step_id," +
                "source_observation_id,valid_from,created_at) VALUES (?,?,?,'ADD',FALSE,TRUE,FALSE,TRUE,1," +
                "'AUTO_INITIAL',?,?,?,?,?)",
            membershipId,
            companyId,
            industryId,
            runId,
            stepId,
            observationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        jdbcTemplate.update(
            "INSERT INTO company_industry_provenances(company_industry_id,company_id,source_run_id,source_step_id," +
                "source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?,?)",
            membershipId,
            companyId,
            runId,
            stepId,
            observationId,
            RESULT_TIME,
            RESULT_TIME,
        )
        return membershipId
    }

    private fun unverifiedCommand(
        fixture: NumberRegistrationFixture,
        idempotencyKey: UUID = UUID.randomUUID(),
        regionId: Long? = regionId("11680"),
    ): RegisterUnverifiedCompanyPersistenceCommand {
        val positionSelection = CompanyRegistrationPositionSelection(true, CompanyPositionName.representative())
        return RegisterUnverifiedCompanyPersistenceCommand(
            accountId = fixture.accountId,
            idempotencyKey = idempotencyKey,
            requestDigest =
                digester.digestUnverifiedRegistration(
                    fixture.connection.connectionId,
                    PreferredBidNoticeAmountRange.ANY,
                    positionSelection,
                ),
            connectionId = fixture.connection.connectionId,
            expectedProfileObservedAt = BASE_TIME.plusSeconds(1),
            regionId = regionId,
            preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.ANY,
            positionSelection = positionSelection,
        )
    }

    @Test
    fun `조회된 업종 중 해제한 항목은 다시 추가하지 않고 남은 업종 근거와 새 주력만 저장한다`() {
        val fixture = insertAcceptedProposal("customized@example.invalid", withConnection = false)
        val dropped = insertIndustry("1440", "토공사업")
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        seedNaraObservations(requireNotNull(connection.runId), fixture.primaryIndustryId, dropped)
        val request =
            verifiedUseCaseCommand(fixture, verifiedManualProfile(fixture, BigDecimal("2000000000")), "4992", listOf("4992", "4991"))

        val registered = verifiedUseCase.register(request)

        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT i.code FROM company_industries m JOIN industries i ON m.industry_id=i.id
                WHERE m.company_id=? AND m.deleted_at IS NULL ORDER BY m.is_primary DESC
                """.trimIndent(),
                String::class.java,
                registered.companyId,
            ),
        ).containsExactly("4992", "4991")
        assertThat(jdbcTemplate.queryForObject("SELECT primary_industry_source FROM company_registration_requests", String::class.java))
            .isEqualTo("USER_SELECTED")
        assertThat(count("company_industry_provenances")).isEqualTo(1)
        assertThat(count("company_construction_capability_entries")).isEqualTo(1)
    }

    @Test
    fun `등록 승격은 고정 NARA report와 current period provenance만 원자 반영하고 회사 기본정보를 보존한다`() {
        val fixture = insertAcceptedProposal("promotion@example.com", withConnection = false)
        val secondaryIndustryId = insertIndustry("1440", "토공사업")
        val uploader = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val uploaderRunId = requireNotNull(uploader.runId)
        seedNaraObservations(uploaderRunId, fixture.primaryIndustryId, secondaryIndustryId)
        val snapshotId = seedReportSnapshot(uploaderRunId, secondaryIndustryId)
        val reusedObservationId = seedReusedPerformanceObservation(uploaderRunId)

        val key = UUID.randomUUID()
        val outcome = port.register(command(fixture, idempotencyKey = key)) as CompanyRegistrationPersistenceOutcome.Registered
        val replay = port.register(command(fixture, idempotencyKey = key)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(outcome.replayed).isFalse()
        assertThat(replay).isEqualTo(outcome.copy(replayed = true))
        assertThat(
            jdbcTemplate.queryForMap(
                "SELECT company_name, representative_name, base_address FROM companies WHERE id=?",
                outcome.companyId,
            ),
        ).containsEntry("company_name", "(주)테스트건설")
            .containsEntry("representative_name", "테스트대표")
            .containsEntry("base_address", "서울특별시 강남구")
        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT industry_id, is_primary, value_source
                FROM company_industries
                WHERE company_id=? AND deleted_at IS NULL
                ORDER BY is_primary DESC, industry_id
                """.trimIndent(),
                outcome.companyId,
            ),
        ).containsExactly(
            mapOf("industry_id" to fixture.primaryIndustryId, "is_primary" to true, "value_source" to "USER_CONFIRMED"),
            mapOf("industry_id" to secondaryIndustryId, "is_primary" to false, "value_source" to "AUTO_INITIAL"),
        )
        assertThat(count("company_industry_provenances")).isEqualTo(2)
        assertThat(count("company_construction_capability_entries")).isEqualTo(1)
        assertThat(count("company_construction_capability_entry_history")).isEqualTo(1)
        assertThat(count("company_construction_capability_provenances")).isEqualTo(1)
        assertThat(count("company_public_certification_values")).isEqualTo(3)
        assertThat(count("company_public_certification_value_history")).isEqualTo(3)
        assertThat(count("company_public_certification_provenances")).isEqualTo(3)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_snapshot_id FROM company_profile_report_projection_states WHERE company_id=?",
                UUID::class.java,
                outcome.companyId,
            ),
        ).isEqualTo(snapshotId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                reusedObservationId,
            ),
        ).isEqualTo(outcome.companyId)
        assertThat(count("company_profile_change_proposals")).isZero()
    }

    @Test
    fun `profile 승격 실패는 회사 생성과 모든 family write를 함께 rollback한다`() {
        val fixture = insertAcceptedProposal("promotion-rollback@example.com", withConnection = false)
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val observationId = seedReusedPerformanceObservation(requireNotNull(connection.runId))
        val existingOwnerId = insertLegacyCompany(OTHER_BUSINESS_NUMBER)
        jdbcTemplate.update(
            "UPDATE company_procurement_performance_observations SET company_id=? WHERE id=?",
            existingOwnerId,
            observationId,
        )
        jdbcTemplate.update(
            "UPDATE company_procurement_performance_observations SET detached_at=? WHERE id=?",
            RESULT_TIME.plusSeconds(1),
            observationId,
        )

        assertThatThrownBy {
            port.register(
                command(
                    fixture,
                    preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.FROM_1_BILLION_TO_5_BILLION,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        assertThat(count("companies")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM companies WHERE preferred_bid_notice_amount_range IS NOT NULL",
                Long::class.java,
            ),
        ).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_registration_requests")).isZero()
        assertThat(count("company_industries")).isZero()
        assertThat(connectionStatus(connection.connectionId)).isEqualTo("ACTIVE")
        assertThat(versionStatus(fixture.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        val preservedObservation =
            jdbcTemplate.queryForMap(
                "SELECT company_id,construction_contract_count,construction_contract_amount,detached_at " +
                    "FROM company_procurement_performance_observations WHERE id=?",
                observationId,
            )
        assertThat(preservedObservation)
            .containsEntry("company_id", existingOwnerId)
            .containsEntry("construction_contract_count", java.math.BigDecimal("2"))
            .containsEntry("construction_contract_amount", java.math.BigDecimal("1000"))
        assertThat(preservedObservation["detached_at"]).isNotNull()
    }

    @Test
    fun `signup 세 step의 실패 terminal도 readiness를 충족해 등록을 끝낸다`() {
        val fixture = insertAcceptedProposal("terminal-failure@example.com")
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_steps
            SET status='PERMANENT_FAILURE', last_failure_category='SAFE_TERMINAL_FAILURE'
            WHERE run_id=(
                SELECT id FROM company_profile_enrichment_runs
                WHERE requested_by_account_id=? AND trigger_type='SIGNUP'
            ) AND step_type='NARA_REGISTERED_INDUSTRIES'
            """.trimIndent(),
            fixture.accountId,
        )

        assertThat(port.register(command(fixture))).isInstanceOf(CompanyRegistrationPersistenceOutcome.Registered::class.java)
    }

    @Test
    fun `signup NARA 승격은 resolved secondary만 추가하고 unmapped는 membership으로 만들지 않는다`() {
        val fixture = insertAcceptedProposal("nara-promotion@example.com", withConnection = false)
        val secondaryIndustryId = insertIndustry("1440", "토공사업")
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        seedNaraObservations(requireNotNull(connection.runId), fixture.primaryIndustryId, secondaryIndustryId)

        val registered = port.register(command(fixture)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_industries WHERE company_id=? AND deleted_at IS NULL",
                Long::class.java,
                registered.companyId,
            ),
        ).isEqualTo(2)
        assertThat(count("company_industry_provenances")).isEqualTo(2)
    }

    @Test
    fun `signup NARA 대표가 onboarding primary와 같으면 상태를 유지하고 대표 provenance를 추가한다`() {
        val fixture = insertAcceptedProposal("representative-match@example.com", withConnection = false)
        val secondaryIndustryId = insertIndustry("1440", "토공사업")
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        seedNaraObservations(requireNotNull(connection.runId), fixture.primaryIndustryId, secondaryIndustryId)

        val registered = port.register(command(fixture)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(selectedRepresentativeIndustryId(registered.companyId)).isEqualTo(fixture.primaryIndustryId)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT observation.raw_industry_code
                FROM company_industry_representative_provenances provenance
                JOIN company_industry_observations observation
                  ON observation.id=provenance.selected_source_observation_id
                WHERE provenance.company_id=?
                """.trimIndent(),
                String::class.java,
                registered.companyId,
            ),
        ).isEqualTo("4991")
    }

    @Test
    fun `signup NARA 대표가 onboarding primary와 다르면 primary 상태와 provenance를 그대로 둔다`() {
        val fixture = insertAcceptedProposal("representative-different@example.com", withConnection = false)
        val secondaryIndustryId = insertIndustry("1440", "토공사업")
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        seedNaraObservations(
            requireNotNull(connection.runId),
            fixture.primaryIndustryId,
            secondaryIndustryId,
            representativeIndustryId = secondaryIndustryId,
        )

        val registered = port.register(command(fixture)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(selectedRepresentativeIndustryId(registered.companyId)).isEqualTo(fixture.primaryIndustryId)
        assertThat(count("company_industry_representative_provenances")).isZero()
    }

    @Test
    fun `signup report 승격은 fixed snapshot의 capability와 세 certification만 초기화한다`() {
        val fixture = insertAcceptedProposal("report-promotion@example.com", withConnection = false)
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val snapshotId = seedReportSnapshot(requireNotNull(connection.runId), fixture.primaryIndustryId)

        val registered = port.register(command(fixture)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(count("company_construction_capability_entries")).isEqualTo(1)
        assertThat(count("company_public_certification_values")).isEqualTo(3)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT last_snapshot_id FROM company_profile_report_projection_states WHERE company_id=?",
                UUID::class.java,
                registered.companyId,
            ),
        ).isEqualTo(snapshotId)
    }

    @Test
    fun `signup performance 승격은 current result가 참조한 unowned reuse observation만 attach한다`() {
        val fixture = insertAcceptedProposal("performance-promotion@example.com", withConnection = false)
        val connection = insertConnection(fixture.accountId, BUSINESS_NUMBER, fixture.primaryIndustryId)
        val observationId = seedReusedPerformanceObservation(requireNotNull(connection.runId))

        val registered = port.register(command(fixture)) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT company_id FROM company_procurement_performance_observations WHERE id=?",
                Long::class.java,
                observationId,
            ),
        ).isEqualTo(registered.companyId)
    }

    private fun insertCompletedSignupRun(
        accountId: Long,
        connectionId: UUID,
    ): UUID {
        val runId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id, account_business_connection_id, requested_by_account_id, trigger_type, status,
                 total_steps, completed_steps, started_at, completed_at, created_at, updated_at)
            VALUES (?, ?, ?, 'SIGNUP', 'COMPLETED', 3, 3, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            accountId,
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(3),
            BASE_TIME,
            BASE_TIME.plusSeconds(3),
        )
        listOf(
            "NARA_REGISTERED_INDUSTRIES",
            "G2B_CAPABILITY_REPORT",
            "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
        ).forEachIndexed { index, stepType ->
            val completedAt = BASE_TIME.plusSeconds(index.toLong() + 1)
            jdbcTemplate.update(
                """
                INSERT INTO company_profile_enrichment_steps
                    (id, run_id, step_type, status, attempt_count, last_attempt_started_at,
                     completed_at, created_at, updated_at)
                VALUES (?, ?, ?, 'NO_DATA', 1, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                runId,
                stepType,
                completedAt,
                completedAt,
                BASE_TIME,
                completedAt,
            )
        }
        return runId
    }

    private fun makeRunPending(runId: UUID) {
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_steps
            SET status='PENDING', attempt_count=0, next_attempt_at=created_at,
                lease_owner=NULL, lease_until=NULL, last_attempt_started_at=NULL,
                last_failure_category=NULL, report_snapshot_id=NULL, completed_at=NULL,
                updated_at=created_at
            WHERE run_id=?
            """.trimIndent(),
            runId,
        )
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_runs
            SET status='PENDING', completed_steps=0, started_at=NULL, completed_at=NULL,
                updated_at=created_at
            WHERE id=?
            """.trimIndent(),
            runId,
        )
    }

    private fun connectionStatus(connectionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connections WHERE id = ?",
                String::class.java,
                connectionId,
            ),
        )

    private fun runStatus(runId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_profile_enrichment_runs WHERE id=?",
                String::class.java,
                runId,
            ),
        )

    private fun selectedRepresentativeIndustryId(companyId: Long): Long? =
        jdbcTemplate.queryForObject(
            """
            SELECT membership.industry_id
            FROM company_industry_representative_states representative
            LEFT JOIN company_industries membership
              ON membership.id=representative.selected_company_industry_id
            WHERE representative.company_id=?
            """.trimIndent(),
            Long::class.java,
            companyId,
        )

    private fun jobStatus(jobId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id = ?",
                String::class.java,
                jobId,
            ),
        )

    private fun versionStatus(versionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_document_versions WHERE id = ?",
                String::class.java,
                versionId,
            ),
        )

    private fun count(tableName: String): Long =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $tableName", Long::class.java))

    private fun regionId(code: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM regions WHERE code = ? AND deleted_at IS NULL",
                Long::class.java,
                code,
            ),
        )

    private fun cleanFixtures() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts, companies, business_identities CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE procurement_company_report_snapshots CASCADE")
        jdbcTemplate.update("DELETE FROM industries WHERE code IN ('1440') OR code LIKE 'TEST-CAP-%'")
        jdbcTemplate.update(
            "UPDATE industries SET is_active=TRUE, deleted_at=NULL WHERE code IN (${V55_ANCHOR_CODES.joinToString { "?" }})",
            *V55_ANCHOR_CODES.toTypedArray(),
        )
    }

    private data class ProposalFixture(
        val accountId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val proposalId: UUID,
        val primaryIndustryId: Long,
    )

    private data class ConnectionFixture(
        val connectionId: UUID,
        val jobId: UUID?,
        val runId: UUID?,
    )

    private data class NumberRegistrationFixture(
        val accountId: Long,
        val primaryIndustryId: Long,
        val connection: ConnectionFixture,
    )

    private data class CorrectionRegistrationFixture(
        val proposal: ProposalFixture,
        val companyId: Long,
        val membershipId: Long,
        val positionId: Long,
        val oldConnectionId: UUID,
        val oldRunId: UUID,
        val targetConnectionId: UUID,
        val targetRunId: UUID,
    )

    private data class DocumentOnlyCorrectionRegistrationFixture(
        val proposal: ProposalFixture,
        val companyId: Long,
        val membershipId: Long,
        val positionId: Long,
        val oldConnectionId: UUID,
    )

    private data class CorrectionRollbackState(
        val companyIndustryId: Long,
        val capabilityId: UUID,
        val certificationId: UUID,
        val performanceId: UUID,
        val proposalId: UUID,
        val proposalItemId: UUID,
        val adminRunId: UUID,
        val snapshotId: UUID,
    )

    private data class NaraObservationSeed(
        val order: Int,
        val code: String,
        val name: String,
        val representative: Boolean,
        val status: String,
        val industryId: Long?,
    )

    private companion object {
        val V55_ANCHOR_CODES = listOf("4989", "4991", "4992", "4993", "4995", "4998", "4999", "6201", "6202", "6203")
        const val BUSINESS_NUMBER = "1234567891"
        const val OTHER_BUSINESS_NUMBER = "1111111119"
        const val CHANGED_BUSINESS_NUMBER = "1248100998"
        val ENRICHMENT_STEP_TYPES =
            listOf(
                "NARA_REGISTERED_INDUSTRIES",
                "G2B_CAPABILITY_REPORT",
                "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE",
            )
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val VERIFICATION_RESULT_DIGEST = "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
        val BASE_TIME: OffsetDateTime = OffsetDateTime.parse("2020-08-13T00:00:00Z")
        val RESULT_TIME: OffsetDateTime = BASE_TIME.plusMinutes(2)
    }
}
