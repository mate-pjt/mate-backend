package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterUnverifiedCompanyUseCase
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyregistration.MissingSignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupBusinessStatusCheck
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegionSourceQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualCapability
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class UnverifiedCompanyRegistrationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: UnverifiedCompanyRegistrationPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var regionSourceQueryPort: UnverifiedCompanyRegionSourceQueryPort

    @Autowired
    private lateinit var registerUseCase: RegisterUnverifiedCompanyUseCase

    @Autowired
    private lateinit var basicProfile: GetCompanyBasicProfileUseCase

    @Autowired
    private lateinit var getConnection: GetCurrentAccountBusinessConnectionUseCase

    @Autowired
    private lateinit var statusWritePort: SignupBusinessStatusWritePort

    @Autowired
    private lateinit var missingStatusWriter: MissingSignupBusinessStatusWritePort

    @Autowired
    private lateinit var transactions: TransactionTemplate

    @MockitoBean
    private lateinit var ntsPort: NtsBusinessVerificationPort

    @Autowired
    private lateinit var profileQueries: SignupCompanyProfileReportQueryPort

    private val digester = CompanyOnboardingRequestDigester()

    @BeforeEach
    fun setUp() {
        cleanFixtures()
        doThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NTS_UNAVAILABLE))
            .`when`(ntsPort)
            .findStatus(BUSINESS_NUMBER)
    }

    @AfterEach
    fun tearDown() = cleanFixtures()

    @Test
    fun `국세청 결과 저장이 취소된 기존 연결은 등록 전에 폐업을 다시 확인해 차단한다`() {
        val fixture = insertFixture("rollback@example.com", BUSINESS_NUMBER, "테스트 회사")
        val runId = getConnection.get(fixture.accountId).enrichmentRun.id
        transactions.executeWithoutResult {
            statusWritePort.saveBusinessStatus(runId, NtsBusinessStatus.CLOSED)
            it.setRollbackOnly()
        }
        assertThat(getConnection.get(fixture.accountId).businessStatus).isNull()
        doAnswer {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
            NtsBusinessStatusResult("03", BASE_TIME)
        }.`when`(ntsPort).findStatus(BUSINESS_NUMBER)

        repeat(2) {
            assertThatThrownBy { registerUseCase.register(useCaseCommand(fixture, null)) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.BUSINESS_CLOSED)
                }
        }

        verify(ntsPort).findStatus(BUSINESS_NUMBER)
        assertThat(getConnection.get(fixture.accountId).businessStatus).isEqualTo(NtsBusinessStatus.CLOSED)
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
    }

    @Test
    fun `국세청 미확인 연결은 조회 직후 수집이 끝나도 등록을 보류하고 재요청에서 폐업을 확인한다`() {
        val fixture = insertFixture("collecting@example.com", BUSINESS_NUMBER, "테스트 회사")
        val command = useCaseCommand(fixture, null)
        val runId = getConnection.get(fixture.accountId).enrichmentRun.id
        markRunning(runId)
        doAnswer {
            val source = it.callRealMethod()
            // 최초 조회 직후, 등록 트랜잭션이 잠금을 얻기 전에 수집을 완료한다.
            jdbcTemplate.update(
                "UPDATE company_profile_enrichment_runs SET status='COMPLETED', completed_steps=3, completed_at=updated_at WHERE id=?",
                runId,
            )
            source
        }.`when`(regionSourceQueryPort).find(fixture.accountId, fixture.connectionId)

        assertThatThrownBy { registerUseCase.register(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.SIGNUP_PROFILE_NOT_READY)
            }
        verifyNoInteractions(ntsPort)
        doAnswer { NtsBusinessStatusResult("03", BASE_TIME) }.`when`(ntsPort).findStatus(BUSINESS_NUMBER)
        assertThatThrownBy { registerUseCase.register(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.BUSINESS_CLOSED)
            }
        verify(ntsPort).findStatus(BUSINESS_NUMBER)
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
    }

    @Test
    fun `국세청 보완 조회는 같은 계정의 미확인 가입 작업에만 한 번 저장한다`() {
        val fixture = insertFixture("missing@example.com", BUSINESS_NUMBER, "테스트 회사")
        val target = requireNotNull(regionSourceQueryPort.find(fixture.accountId, fixture.connectionId)?.statusCheck)
        val wrong = SignupBusinessStatusCheck(target.accountId, target.connectionId, UUID.randomUUID(), target.businessNumber)

        assertThat(missingStatusWriter.saveIfCurrent(wrong, NtsBusinessStatus.ACTIVE)).isFalse()
        assertThat(missingStatusWriter.saveIfCurrent(target, NtsBusinessStatus.CLOSED)).isTrue()
        assertThat(missingStatusWriter.saveIfCurrent(target, NtsBusinessStatus.ACTIVE)).isFalse()
        assertThat(getConnection.get(fixture.accountId).businessStatus).isEqualTo(NtsBusinessStatus.CLOSED)
    }

    @Test
    fun `국세청 폐업 결과는 현재 연결에 남고 나라장터 기본정보 유무와 관계없이 회사 등록을 막는다`() {
        val fixture = insertFixture("closed@example.com", BUSINESS_NUMBER, "테스트 회사")
        val current = getConnection.get(fixture.accountId)
        assertThat(current.businessStatus).isNull()
        statusWritePort.saveBusinessStatus(current.enrichmentRun.id, NtsBusinessStatus.CLOSED)

        val closed = getConnection.get(fixture.accountId)
        assertThat(closed.businessStatus).isEqualTo(NtsBusinessStatus.CLOSED)
        assertThat(closed.companyProfile.companyName).isEqualTo("테스트 회사")
        assertThat(port.register(command(fixture))).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.BusinessClosed)
        markRunning(current.enrichmentRun.id)
        jdbcTemplate.update("DELETE FROM account_business_connection_company_profiles WHERE connection_id=?", fixture.connectionId)
        assertThatThrownBy { registerUseCase.register(useCaseCommand(fixture, null)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.BUSINESS_CLOSED)
            }
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
    }

    @Test
    fun `부분 실패를 포함한 terminal 세 step이면 공개 회사명으로 미인증 회사와 최초 ADMIN을 원자 생성한다`() {
        val fixture = insertFixture("register@example.com", BUSINESS_NUMBER, "(주)테스트")
        val legacyJobId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO account_business_connection_enrichment_jobs
                (id, connection_id, status, attempt_count, next_attempt_at, created_at, updated_at)
            VALUES (?, ?, 'PENDING', 0, ?, ?, ?)
            """.trimIndent(),
            legacyJobId,
            fixture.connectionId,
            BASE_TIME,
            BASE_TIME,
            BASE_TIME,
        )

        val regionSource = requireNotNull(regionSourceQueryPort.find(fixture.accountId, fixture.connectionId))
        assertThat(regionSource.baseAddress).isEqualTo("서울특별시 강남구 테헤란로 1")
        assertThat(regionSource.observedAt).isEqualTo(BASE_TIME.plusSeconds(1))

        val outcome = port.register(command(fixture)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered

        assertThat(outcome.replayed).isFalse()
        val claimedRegionSource = requireNotNull(regionSourceQueryPort.find(fixture.accountId, fixture.connectionId))
        assertThat(claimedRegionSource.baseAddress).isEqualTo(regionSource.baseAddress)
        assertThat(claimedRegionSource.observedAt).isEqualTo(regionSource.observedAt)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT c.verification_status = 'UNVERIFIED'
                       AND c.company_name = '(주)테스트'
                       AND c.representative_name IS NULL
                       AND c.opening_date IS NULL
                       AND c.preferred_bid_notice_amount_range = 'ANY'
                       AND c.region_id = ?
                       AND i.unverified_company_id = c.id
                       AND connection.status = 'CLAIMED'
                       AND position.type = 'REPRESENTATIVE'
                       AND (SELECT count(*) FROM company_membership_permissions p WHERE p.membership_id=m.id) = 15
                       AND request.created_at = request.completed_at
                FROM companies c
                JOIN business_identities i ON i.business_number=c.business_number
                JOIN company_memberships m ON m.company_id=c.id
                JOIN company_positions position ON position.id=m.position_id
                JOIN account_business_connections connection ON connection.id=?
                JOIN unverified_company_registration_requests request ON request.company_id=c.id
                WHERE c.id=?
                """.trimIndent(),
                Boolean::class.java,
                regionId("11680"),
                fixture.connectionId,
                outcome.companyId,
            ),
        ).isTrue()
        assertThat(count("company_positions")).isEqualTo(1)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connection_enrichment_jobs WHERE id=?",
                String::class.java,
                legacyJobId,
            ),
        ).isEqualTo("CANCELLED")
    }

    @Test
    fun `지역 계산 뒤 회사 기본정보가 바뀌면 주소와 지역을 섞어 저장하지 않는다`() {
        val fixture = insertFixture("stale-region@example.com", BUSINESS_NUMBER, "테스트 회사")
        val command = command(fixture)
        jdbcTemplate.update(
            """
            UPDATE account_business_connection_company_profiles
            SET observed_at = ?, updated_at = ?
            WHERE connection_id = ?
            """.trimIndent(),
            BASE_TIME.plusSeconds(2),
            BASE_TIME.plusSeconds(2),
            fixture.connectionId,
        )

        assertThat(port.register(command)).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.StateConflict)
        assertThat(count("companies")).isZero()
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
    }

    @Test
    fun `비대표자는 대표자 예약 직급과 사용자 회사 직급을 만들고 ADMIN 권한을 받는다`() {
        val fixture = insertFixture("custom@example.com", BUSINESS_NUMBER, "테스트 회사")

        val outcome =
            port.register(command(fixture, representative = false, positionName = "팀장"))
                as UnverifiedCompanyRegistrationPersistenceOutcome.Registered

        assertThat(outcome.positionName).isEqualTo("팀장")
        assertThat(outcome.representative).isFalse()
        assertThat(count("company_positions")).isEqualTo(2)
        assertThat(count("company_membership_permissions")).isEqualTo(15)
    }

    @Test
    fun `같은 계정과 사업자번호의 가입 조회가 끝난 뒤 최종 실패한 실적 단계만 구분한다`() {
        val fixture = insertFixture("performance@example.invalid", BUSINESS_NUMBER, "합성 회사")
        val number = BusinessNumber.of(BUSINESS_NUMBER)
        val accountId = fixture.accountId
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId, number)).isTrue()
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId + 1, number)).isFalse()
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId, BusinessNumber.of("1248100998"))).isFalse()

        // 자료 없음과 업종 조회 실패는 실적 조회 실패가 아니다.
        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_steps
            SET status = CASE WHEN step_type='NARA_REGISTERED_INDUSTRIES' THEN 'PERMANENT_FAILURE' ELSE 'NO_DATA' END,
                last_failure_category = CASE WHEN step_type='NARA_REGISTERED_INDUSTRIES' THEN 'SOURCE_UNAVAILABLE' END
            WHERE run_id IN (SELECT id FROM company_profile_enrichment_runs WHERE account_business_connection_id=?)
            """.trimIndent(),
            fixture.connectionId,
        )
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId, number)).isFalse()

        fun setPerformanceFailure(
            status: String,
            category: String,
        ) {
            jdbcTemplate.update(
                """
                UPDATE company_profile_enrichment_steps SET status=?, last_failure_category=?
                WHERE step_type='PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE'
                  AND run_id IN (SELECT id FROM company_profile_enrichment_runs WHERE account_business_connection_id=?)
                """.trimIndent(),
                status,
                category,
                fixture.connectionId,
            )
        }

        setPerformanceFailure("PERMANENT_FAILURE", "SOURCE_UNAVAILABLE")
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId, number)).isTrue()

        setPerformanceFailure("IDENTITY_MISMATCH", "PUBLIC_STATS_IDENTITY_MISMATCH")
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId, number)).isTrue()

        jdbcTemplate.update(
            """
            UPDATE company_profile_enrichment_runs SET status='RUNNING', completed_steps=2, completed_at=NULL
            WHERE account_business_connection_id=?
            """.trimIndent(),
            fixture.connectionId,
        )
        assertThat(profileQueries.hasFailedPerformanceLookup(accountId, number)).isFalse()
    }

    @Test
    fun `본인의 완료된 번호 조회에서만 업종을 제안하고 등록은 직접 선택한 전체 업종을 우선한다`() {
        val fixture = insertFixture("explicit@example.invalid", BUSINESS_NUMBER, "합성 회사")
        val observed = seedRepresentativeIndustryObservation(fixture.connectionId)
        val number = BusinessNumber.of(BUSINESS_NUMBER)
        assertThat(profileQueries.findRegisteredIndustries(fixture.accountId, number).map { it.industryId }).containsExactly(observed)
        assertThat(profileQueries.findRegisteredIndustries(fixture.accountId + 1, number)).isEmpty()
        val request =
            useCaseCommand(fixture, null).copy(
                primaryIndustryCode = "4992",
                industryCodes = listOf("4992", "4989"),
            )

        val registered = registerUseCase.register(request)

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT industry_id FROM company_industries WHERE company_id=? AND deleted_at IS NULL ORDER BY is_primary DESC",
                Long::class.java,
                registered.companyId,
            ),
        ).containsExactly(industryId("4992"), industryId("4989"))
        assertThat(profileQueries.findRegisteredIndustries(fixture.accountId, number)).isEmpty()
        assertThat(profileQueries.hasFailedPerformanceLookup(fixture.accountId, number)).isFalse()
        assertThat(registerUseCase.register(request.copy(industryCodes = listOf("4989", "4992")))).isEqualTo(registered)
        assertThatThrownBy { registerUseCase.register(request.copy(primaryIndustryCode = "4989")) }
            .isInstanceOf(MateException::class.java)
    }

    @Test
    fun `없는 업종과 해제한 업종의 수기 실적은 번호 연결과 회사 등록을 변경하지 않는다`() {
        val fixture = insertFixture("invalid@example.invalid", BUSINESS_NUMBER, "합성 회사")
        val request = useCaseCommand(fixture, null).copy(primaryIndustryCode = "4992", industryCodes = listOf("4992"))
        assertThatThrownBy { registerUseCase.register(request.copy(primaryIndustryCode = "missing", industryCodes = listOf("missing"))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_NOT_AVAILABLE)
            }
        assertThatThrownBy { registerUseCase.register(request.copy(industryCodes = listOf("4992", "missing"))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        assertThatThrownBy { registerUseCase.register(request.copy(manualProfile = manualProfile(BigDecimal.ONE))) }
            .isInstanceOf(MateException::class.java)
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
    }

    @Test
    fun `NARA가 대표 업종을 명확히 확인하면 그 활성 업종만 AUTO 주력으로 옮긴다`() {
        val fixture = insertFixture("industry@example.com", BUSINESS_NUMBER, "테스트 회사")
        val industryId = seedRepresentativeIndustryObservation(fixture.connectionId)

        val outcome = port.register(command(fixture)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered

        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT membership.industry_id = ?
                       AND membership.is_primary = TRUE
                       AND membership.value_source = 'AUTO_INITIAL'
                       AND representative.representative_status = 'SELECTED'
                       AND representative.value_source = 'AUTO_INITIAL'
                       AND history.action = 'INITIAL'
                       AND history.after_status = 'SELECTED'
                       AND history.after_selected_company_industry_id = membership.id
                       AND history.resulting_version = 1
                       AND history.value_source = 'AUTO_INITIAL'
                       AND history.source_run_id = representative.source_run_id
                       AND history.source_step_id = representative.source_step_id
                       AND history.source_observation_id = representative.source_observation_id
                       AND history.valid_to IS NULL
                FROM company_industries membership
                JOIN company_industry_representative_states representative
                  ON representative.selected_company_industry_id=membership.id
                JOIN company_industry_representative_history history
                  ON history.company_id=representative.company_id
                WHERE membership.company_id=?
                """.trimIndent(),
                Boolean::class.java,
                industryId,
                outcome.companyId,
            ),
        ).isTrue()
    }

    @Test
    fun `NARA에 대표 표시가 없으면 NONE 최초 상태와 열린 이력을 같이 저장한다`() {
        val fixture = insertFixture("no-representative@example.com", BUSINESS_NUMBER, "테스트 회사")
        seedRepresentativeIndustryObservation(fixture.connectionId, representative = false)

        val outcome = port.register(command(fixture)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered

        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT representative.representative_status = 'NONE'
                       AND representative.selected_company_industry_id IS NULL
                       AND representative.version = 1
                       AND representative.value_source = 'AUTO_INITIAL'
                       AND representative.source_observation_id IS NULL
                       AND history.action = 'INITIAL'
                       AND history.before_status IS NULL
                       AND history.after_status = 'NONE'
                       AND history.after_selected_company_industry_id IS NULL
                       AND history.resulting_version = 1
                       AND history.value_source = 'AUTO_INITIAL'
                       AND history.source_run_id = representative.source_run_id
                       AND history.source_step_id = representative.source_step_id
                       AND history.source_observation_id IS NULL
                       AND history.valid_to IS NULL
                FROM company_industry_representative_states representative
                JOIN company_industry_representative_history history
                  ON history.company_id=representative.company_id
                WHERE representative.company_id=?
                """.trimIndent(),
                Boolean::class.java,
                outcome.companyId,
            ),
        ).isTrue()
    }

    @Test
    fun `같은 key와 같은 요청은 결과를 replay하고 같은 key의 다른 요청은 충돌한다`() {
        val fixture = insertFixture("replay@example.com", BUSINESS_NUMBER, "테스트 회사")
        val key = UUID.randomUUID()
        val first = port.register(command(fixture, key)) as UnverifiedCompanyRegistrationPersistenceOutcome.Registered

        val replay = port.register(command(fixture, key))
        val conflict = port.register(command(fixture, key, preferred = PreferredBidNoticeAmountRange.AT_LEAST_5_BILLION))

        assertThat(replay).isEqualTo(first.copy(replayed = true))
        assertThat(conflict).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.IdempotencyConflict)
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `application은 성공 뒤 CLAIMED 연결의 같은 요청을 원래 등록 결과로 다시 반환한다`() {
        val fixture = insertFixture("application-replay@example.com", BUSINESS_NUMBER, "테스트 회사")
        val command =
            RegisterUnverifiedCompanyCommand(
                accountId = fixture.accountId,
                idempotencyKey = UUID.randomUUID(),
                connectionId = fixture.connectionId,
                preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.ANY,
                representative = true,
                positionName = null,
            )

        val first = registerUseCase.register(command)
        val replay = registerUseCase.register(command)

        // 국세청 연동이 없어도 첫 등록은 기존 흐름으로 처리하며 등록 완료 후에는 외부 호출이 없다.
        verify(ntsPort).findStatus(BUSINESS_NUMBER)
        assertThat(replay).isEqualTo(first)
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("CLAIMED")
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("company_memberships")).isEqualTo(1)
        assertThat(count("unverified_company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `번호 등록에서 미보유 답변을 재조회하고 같은 키로 다른 답변을 보내면 충돌한다`() {
        val fixture = insertFixture("license@example.com", BUSINESS_NUMBER, "테스트 회사")
        val manual = CompanyRegistrationManualProfile(null, emptyMap(), representativeLicense = false)
        val command = useCaseCommand(fixture, manual)
        val registered = registerUseCase.register(command)

        assertThat(registerUseCase.register(command)).isEqualTo(registered)
        assertThatThrownBy { registerUseCase.register(command.copy(manualProfile = manual.copy(representativeLicense = true))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyRegistrationErrorCode.IDEMPOTENCY_CONFLICT)
            }
        val profile = basicProfile.get(GetCompanyBasicProfileCommand(fixture.accountId, registered.companyId))
        assertThat(profile.registrationRepresentativeLicense).isFalse()
        assertThat(count("company_construction_capability_entries")).isZero()
    }

    @Test
    fun `실적 조회 실패 뒤 직접 입력한 값은 미인증 회사와 같은 transaction에서 저장되고 재요청은 다시 쓰지 않는다`() {
        val fixture = insertFixture("manual@example.com", BUSINESS_NUMBER, "테스트 회사")
        val command = useCaseCommand(fixture, manualProfile(BigDecimal("1500000000")))

        val first = registerUseCase.register(command)
        val replay = registerUseCase.register(command)

        assertThat(replay).isEqualTo(first)
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT amount_krw = 1500000000 AND assessment_year = 2025 AND representative_license = TRUE
                       AND assessment_subject_name = '금속창호공사업' AND value_source = 'ADMIN_MANUAL'
                       AND confirmed_by_account_id = ?
                FROM company_construction_capability_entries WHERE company_id = ?
                """.trimIndent(),
                Boolean::class.java,
                fixture.accountId,
                first.companyId,
            ),
        ).isTrue()
        assertThat(
            jdbcTemplate.queryForList(
                """
                SELECT certification_type || '=' || certification_status
                FROM company_public_certification_values
                WHERE company_id = ? AND value_source = 'ADMIN_MANUAL' AND is_active
                ORDER BY certification_type
                """.trimIndent(),
                String::class.java,
                first.companyId,
            ),
        ).containsExactly("DISABLED_OWNED=NO", "SOCIAL_ENTERPRISE=UNKNOWN", "WOMEN_OWNED=YES")
        assertThat(count("company_construction_capability_entries")).isEqualTo(1)
        assertThat(count("unverified_company_registration_requests")).isEqualTo(1)
    }

    @Test
    fun `직접 입력한 값이 수기 규칙에 어긋나면 회사와 소속까지 모두 되돌린다`() {
        val fixture = insertFixture("manual-invalid@example.com", BUSINESS_NUMBER, "테스트 회사")

        assertThatThrownBy { registerUseCase.register(useCaseCommand(fixture, manualProfile(BigDecimal("1.5")))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyProfileManualErrorCode.INVALID_CAPABILITY_INPUT)
            }

        assertThat(count("companies")).isZero()
        assertThat(count("company_memberships")).isZero()
        assertThat(count("company_construction_capability_entries")).isZero()
        assertThat(count("company_public_certification_values")).isZero()
        assertThat(count("unverified_company_registration_requests")).isZero()
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
    }

    @Test
    fun `REGISTERED 기본정보에 회사명이 없으면 아무것도 생성하지 않는다`() {
        val fixture = insertFixture("missing@example.com", BUSINESS_NUMBER, null)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.SignupProfileNotReady)
        assertThat(count("companies")).isZero()
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
    }

    @Test
    fun `같은 번호의 다른 connection은 첫 회사 생성 뒤 명시적 회사 존재 충돌이며 그대로 ACTIVE다`() {
        val first = insertFixture("first@example.com", BUSINESS_NUMBER, "테스트 회사")
        val second = insertFixture("second@example.com", BUSINESS_NUMBER, "테스트 회사")
        port.register(command(first))

        val outcome = port.register(command(second))

        assertThat(outcome).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists)
        assertThat(connectionStatus(second.connectionId)).isEqualTo("ACTIVE")
        assertThat(count("companies")).isEqualTo(1)
    }

    @Test
    fun `탈퇴로 닫힌 회사의 사업자번호는 새 회사로 다시 등록할 수 있다`() {
        val previous = insertFixture("closed@example.com", BUSINESS_NUMBER, "테스트 회사")
        port.register(command(previous))
        jdbcTemplate.update("UPDATE business_identities SET unverified_company_id=NULL WHERE business_number=?", BUSINESS_NUMBER)
        jdbcTemplate.update("UPDATE companies SET deleted_at=now() WHERE business_number=?", BUSINESS_NUMBER)
        val next = insertFixture("next@example.com", BUSINESS_NUMBER, "테스트 회사")

        val outcome = port.register(command(next))

        assertThat(outcome).isInstanceOf(UnverifiedCompanyRegistrationPersistenceOutcome.Registered::class.java)
        assertThat(count("companies WHERE deleted_at IS NULL")).isEqualTo(1)
        assertThat(count("companies")).isEqualTo(2)
    }

    @Test
    fun `이미 다른 회사에 ACTIVE 소속인 계정은 connection과 identity를 변경하지 않는다`() {
        val fixture = insertFixture("member@example.com", BUSINESS_NUMBER, "새 회사")
        insertExistingMembership(fixture.accountId)

        val outcome = port.register(command(fixture))

        assertThat(outcome).isEqualTo(UnverifiedCompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany)
        assertThat(connectionStatus(fixture.connectionId)).isEqualTo("ACTIVE")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT unverified_company_id IS NULL FROM business_identities WHERE business_number=?",
                Boolean::class.java,
                BUSINESS_NUMBER,
            ),
        ).isTrue()
        assertThat(count("companies")).isEqualTo(1)
        assertThat(count("unverified_company_registration_requests")).isZero()
    }

    @Test
    fun `같은 사업자번호를 두 계정이 동시에 등록하면 한 건만 생성되고 다른 요청은 회사 존재 충돌이다`() {
        val first = insertFixture("race-one@example.com", BUSINESS_NUMBER, "테스트 회사")
        val second = insertFixture("race-two@example.com", BUSINESS_NUMBER, "테스트 회사")
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(first, second).map { fixture ->
                    executor.submit<UnverifiedCompanyRegistrationPersistenceOutcome> {
                        ready.countDown()
                        start.await(5, TimeUnit.SECONDS)
                        port.register(command(fixture))
                    }
                }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            val outcomes = futures.map { it.get(15, TimeUnit.SECONDS) }

            assertThat(outcomes.count { it is UnverifiedCompanyRegistrationPersistenceOutcome.Registered }).isEqualTo(1)
            assertThat(outcomes.count { it == UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists }).isEqualTo(1)
            assertThat(count("companies")).isEqualTo(1)
            assertThat(count("company_memberships")).isEqualTo(1)
            assertThat(count("unverified_company_registration_requests")).isEqualTo(1)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    private fun insertFixture(
        email: String,
        businessNumber: String,
        companyName: String?,
    ): Fixture {
        val accountId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts(email,status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    email,
                ),
            )
        val connectionId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO business_identities(business_number,status,created_at,updated_at)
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
                (id,account_id,business_number,status,source,connected_at,created_at,updated_at)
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
            INSERT INTO account_business_connection_company_profiles
                (connection_id,lookup_status,company_name,base_address,observed_at,created_at,updated_at)
            VALUES (?, 'REGISTERED', ?, '서울특별시 강남구 테헤란로 1', ?, ?, ?)
            """.trimIndent(),
            connectionId,
            companyName,
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(1),
        )
        insertCompletedRun(accountId, connectionId)
        return Fixture(accountId, connectionId)
    }

    private fun markRunning(runId: UUID) {
        jdbcTemplate.update(
            "UPDATE company_profile_enrichment_runs SET status='RUNNING', completed_steps=2, completed_at=NULL WHERE id=?",
            runId,
        )
    }

    private fun insertCompletedRun(
        accountId: Long,
        connectionId: UUID,
    ) {
        val runId = UUID.randomUUID()
        jdbcTemplate.update(
            """
            INSERT INTO company_profile_enrichment_runs
                (id,account_business_connection_id,requested_by_account_id,trigger_type,status,total_steps,
                 completed_steps,started_at,completed_at,created_at,updated_at)
            VALUES (?, ?, ?, 'SIGNUP', 'COMPLETED', 3, 3, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            connectionId,
            accountId,
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(4),
            BASE_TIME,
            BASE_TIME.plusSeconds(4),
        )
        val statuses =
            listOf(
                Triple("NARA_REGISTERED_INDUSTRIES", "NO_DATA", null),
                Triple("G2B_CAPABILITY_REPORT", "PERMANENT_FAILURE", "SOURCE_UNAVAILABLE"),
                Triple("PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE", "NO_DATA", null),
            )
        statuses.forEachIndexed { index, (type, status, failure) ->
            val completedAt = BASE_TIME.plusSeconds(index.toLong() + 1)
            jdbcTemplate.update(
                """
                INSERT INTO company_profile_enrichment_steps
                    (id,run_id,step_type,status,attempt_count,last_attempt_started_at,last_failure_category,
                     completed_at,created_at,updated_at)
                VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                runId,
                type,
                status,
                completedAt,
                failure,
                completedAt,
                BASE_TIME,
                completedAt,
            )
        }
    }

    private fun seedRepresentativeIndustryObservation(
        connectionId: UUID,
        representative: Boolean = true,
    ): Long {
        val runId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM company_profile_enrichment_runs WHERE account_business_connection_id=?",
                    UUID::class.java,
                    connectionId,
                ),
            )
        val stepId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM company_profile_enrichment_steps WHERE run_id=? AND step_type='NARA_REGISTERED_INDUSTRIES'",
                    UUID::class.java,
                    runId,
                ),
            )
        val industryId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM industries WHERE code='4991' AND is_active=TRUE AND deleted_at IS NULL",
                    Long::class.java,
                ),
            )
        jdbcTemplate.update(
            "UPDATE company_profile_enrichment_steps SET status='SUCCESS' WHERE id=?",
            stepId,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_industry_observations
                (run_id,step_id,registration_order,raw_industry_code,raw_industry_name,representative,
                 normalized_source_name,resolution_status,resolution_kind,matched_industry_id,observed_at,created_at)
            VALUES (?, ?, 1, '4991', '금속창호공사업', ?, '금속창호공사업', 'RESOLVED',
                    'CURRENT_CODE', ?, ?, ?)
            """.trimIndent(),
            runId,
            stepId,
            representative,
            industryId,
            BASE_TIME.plusSeconds(1),
            BASE_TIME.plusSeconds(1),
        )
        return industryId
    }

    private fun insertExistingMembership(accountId: Long) {
        val companyId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,created_at,updated_at)
                    VALUES ('CLIENT','기존 회사','9876543210','기존 대표','LEGACY',?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    BASE_TIME,
                    BASE_TIME,
                ),
            )
        val positionId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO company_positions(company_id,type,name,version,created_at,updated_at)
                    VALUES (?,'REPRESENTATIVE','대표자',1,?,?) RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    companyId,
                    BASE_TIME,
                    BASE_TIME,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO company_memberships(account_id,company_id,position_id,version,status,joined_at,created_at,updated_at)
            VALUES (?,?,?,1,'ACTIVE',?,?,?)
            """.trimIndent(),
            accountId,
            companyId,
            positionId,
            BASE_TIME,
            BASE_TIME,
            BASE_TIME,
        )
    }

    private fun command(
        fixture: Fixture,
        key: UUID = UUID.randomUUID(),
        preferred: PreferredBidNoticeAmountRange? = PreferredBidNoticeAmountRange.ANY,
        representative: Boolean = true,
        positionName: String? = null,
    ): RegisterUnverifiedCompanyPersistenceCommand {
        val selection =
            if (representative) {
                CompanyRegistrationPositionSelection(true, CompanyPositionName.representative())
            } else {
                CompanyRegistrationPositionSelection(false, CompanyPositionName.custom(requireNotNull(positionName)))
            }
        return RegisterUnverifiedCompanyPersistenceCommand(
            accountId = fixture.accountId,
            idempotencyKey = key,
            requestDigest = digester.digestUnverifiedRegistration(fixture.connectionId, preferred, selection),
            connectionId = fixture.connectionId,
            expectedProfileObservedAt = BASE_TIME.plusSeconds(1),
            regionId = regionId("11680"),
            preferredBidNoticeAmountRange = preferred,
            positionSelection = selection,
        )
    }

    private fun useCaseCommand(
        fixture: Fixture,
        manualProfile: CompanyRegistrationManualProfile?,
    ): RegisterUnverifiedCompanyCommand =
        RegisterUnverifiedCompanyCommand(
            accountId = fixture.accountId,
            idempotencyKey = UUID.randomUUID(),
            connectionId = fixture.connectionId,
            preferredBidNoticeAmountRange = null,
            representative = true,
            positionName = null,
            manualProfile = manualProfile,
        )

    private fun manualProfile(amountKrw: BigDecimal): CompanyRegistrationManualProfile =
        CompanyRegistrationManualProfile(
            CompanyRegistrationManualCapability(industryId("4991"), "금속창호공사업", amountKrw, 2025, true),
            mapOf(
                ProcurementCompanyCertificationType.WOMEN_OWNED to true,
                ProcurementCompanyCertificationType.DISABLED_OWNED to false,
                ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE to null,
            ),
        )

    private fun industryId(code: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM industries WHERE code = ? AND is_active = TRUE AND deleted_at IS NULL",
                Long::class.java,
                code,
            ),
        )

    private fun connectionStatus(connectionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM account_business_connections WHERE id=?",
                String::class.java,
                connectionId,
            ),
        )

    private fun regionId(code: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM regions WHERE code = ? AND deleted_at IS NULL",
                Long::class.java,
                code,
            ),
        )

    private fun count(table: String): Long = requireNotNull(jdbcTemplate.queryForObject("SELECT count(*) FROM $table", Long::class.java))

    private fun cleanFixtures() {
        jdbcTemplate.execute("TRUNCATE TABLE accounts, companies, business_identities CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE procurement_company_report_snapshots CASCADE")
    }

    private data class Fixture(
        val accountId: Long,
        val connectionId: UUID,
    )

    private companion object {
        const val BUSINESS_NUMBER = "1234567891"
        val BASE_TIME: OffsetDateTime = OffsetDateTime.parse("2020-08-26T00:00:00Z")
    }
}
