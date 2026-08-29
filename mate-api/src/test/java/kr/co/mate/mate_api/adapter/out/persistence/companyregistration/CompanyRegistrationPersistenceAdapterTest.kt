package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationRequestDigestPolicy
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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
    private lateinit var proposalQueryPort: CompanyRegistrationProposalQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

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
                    positionSelection = request.positionSelection,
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
    fun `외부 인증자가 기존 회사를 재사용하면 새 관리자와 같은 회사 구성원 검토 case를 함께 만든다`() {
        val numberFixture = prepareNumberRegistration("existing-owner@example.com")
        val unverified =
            unverifiedPort.register(unverifiedCommand(numberFixture))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered
        val proposal = insertAcceptedProposal("external-verifier@example.com")

        val registered =
            port.register(
                command(proposal, conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isEqualTo(unverified.companyId)
        assertThat(registered.registrationMode).isEqualTo(CompanyRegistrationMode.CONVERTED)
        assertThat(requireNotNull(registered.conflict).type.name).isEqualTo("IN_PLACE_MEMBER_REVIEW")
        assertThat(registered.conflict?.decisionDueAt).isNull()
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(2)
        assertThat(count("company_merge_cases")).isEqualTo(1)
    }

    @Test
    fun `기존 회사 재사용 인증자는 자유 입력 custom 직급과 ADMIN 최소 권한으로 합류한다`() {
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
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isEqualTo(unverified.companyId)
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
        val dueAt = OffsetDateTime.now().plusDays(7)

        val registered =
            port.register(
                command(
                    proposal,
                    conflictChoice = CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED,
                    conflictProtectionDueAt = dueAt,
                ),
            ) as CompanyRegistrationPersistenceOutcome.Registered

        assertThat(registered.companyId).isNotEqualTo(unverified.companyId)
        assertThat(registered.registrationMode).isEqualTo(CompanyRegistrationMode.CREATED)
        assertThat(requireNotNull(registered.conflict).sourceCompanyId).isEqualTo(unverified.companyId)
        assertThat(registered.conflict?.decisionDueAt).isEqualTo(dueAt)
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

        assertThat(port.register(command(proposal, conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING)))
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
        conflictProtectionDueAt: OffsetDateTime? = null,
    ): RegisterVerifiedCompanyPersistenceCommand {
        val proposalId = CompanyRegistrationProposalId(fixture.proposalId)
        val proposalRevision = CompanyRegistrationProposalRevision(revision)
        val industryCode = CompanyRegistrationPrimaryIndustryCode.of(primaryIndustryCode)
        val positionSelection =
            kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection(
                representative,
                if (representative) {
                    kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
                        .representative()
                } else {
                    kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
                        .custom(requireNotNull(positionName))
                },
            )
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
            conflictProtectionDueAt,
        )
    }

    /** 문서와 current version의 deferrable 순환 FK를 생산 경로처럼 한 transaction에서 만든다. */
    private fun insertAcceptedProposal(
        email: String,
        withConnection: Boolean = true,
        existingAccountId: Long? = null,
    ): ProposalFixture =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                insertAcceptedProposalInTransaction(email, withConnection, existingAccountId)
            },
        )

    private fun insertAcceptedProposalInTransaction(
        email: String,
        withConnection: Boolean,
        existingAccountId: Long?,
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
            BUSINESS_NUMBER,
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
        if (withConnection) insertConnection(accountId, BUSINESS_NUMBER, primaryIndustryId)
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

    private fun seedReportSnapshot(
        runId: UUID,
        industryId: Long,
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
                    BUSINESS_NUMBER,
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

    private fun prepareNumberRegistration(email: String): NumberRegistrationFixture {
        val accountId = insertAccount(email)
        val primaryIndustryId = findOrInsertIndustry("4991", "금속창호공사업")
        val connection = insertConnection(accountId, BUSINESS_NUMBER, primaryIndustryId)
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
        jdbcTemplate.update("DELETE FROM industries WHERE code IN ('1440')")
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
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val VERIFICATION_RESULT_DIGEST = "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
        val BASE_TIME: OffsetDateTime = OffsetDateTime.parse("2020-08-13T00:00:00Z")
        val RESULT_TIME: OffsetDateTime = BASE_TIME.plusMinutes(2)
    }
}
