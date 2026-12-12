package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentStepResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileLookupStatus
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionClearOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCompanyProfileRecord
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCreationOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCurrentRecord
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CreateAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnection
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class AccountBusinessConnectionServiceTest {
    private val persistence = mock(AccountBusinessConnectionPersistencePort::class.java)
    private val reportQuery = mock(SignupCompanyProfileReportQueryPort::class.java)
    private val service =
        AccountBusinessConnectionService(
            persistence,
            reportQuery,
            SignupCompanyProfileResultFactory(),
            CompanyOnboardingRequestDigester(),
            Clock.fixed(Instant.parse("2026-08-13T01:00:00Z"), ZoneOffset.UTC),
        )

    @Test
    fun `같은 멱등 키의 하이픈 포함과 미포함 번호는 같은 정규화 payload digest로 저장한다`() {
        val key = UUID.randomUUID()
        `when`(persistence.create(anyCreateCommand()))
            .thenReturn(AccountBusinessConnectionCreationOutcome.Accepted(current(), false))

        service.create(CreateAccountBusinessConnectionCommand(ACCOUNT_ID, key, "123-45-67891"))
        service.create(CreateAccountBusinessConnectionCommand(ACCOUNT_ID, key, "1234567891"))

        val captor = ArgumentCaptor.forClass(CreateAccountBusinessConnectionPersistenceCommand::class.java)
        verify(persistence, org.mockito.Mockito.times(2)).create(captor.capture() ?: placeholder())
        assertThat(captor.allValues.map { it.businessNumber.value }).containsOnly("1234567891")
        assertThat(captor.allValues.map { it.requestDigest.value }.distinct()).hasSize(1)
        assertThat(captor.allValues.first().toString()).doesNotContain("1234567891", "123-45-67891")
    }

    @Test
    fun `생성 충돌은 회사 정보를 노출하지 않는 공개 오류로 변환한다`() {
        val scenarios =
            listOf(
                AccountBusinessConnectionCreationOutcome.AccountNotActive to AccountErrorCode.ACCOUNT_NOT_ACTIVE,
                AccountBusinessConnectionCreationOutcome.AccountAlreadyHasCompany to
                    AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY,
                AccountBusinessConnectionCreationOutcome.BusinessAlreadyVerified to
                    AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED,
                AccountBusinessConnectionCreationOutcome.ActiveConnectionConflict to
                    AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT,
                AccountBusinessConnectionCreationOutcome.IdempotencyConflict to
                    AccountBusinessConnectionErrorCode.IDEMPOTENCY_CONFLICT,
            )

        scenarios.forEach { (outcome, expectedError) ->
            `when`(persistence.create(anyCreateCommand())).thenReturn(outcome)

            assertThatThrownBy {
                service.create(CreateAccountBusinessConnectionCommand(ACCOUNT_ID, UUID.randomUUID(), "1234567891"))
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(expectedError)
                assertThat(it.message).doesNotContain("1234567891")
            }
        }
    }

    @Test
    fun `현재 연결 조회는 업종 context를 반환하고 연결이 없으면 NOT_FOUND다`() {
        val industry =
            kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPrimaryIndustryRecord(
                10L,
                "4991",
                "금속창호공사업",
                NOW,
            )
        `when`(persistence.findCurrent(ACCOUNT_ID)).thenReturn(current(industry)).thenReturn(null)

        val result = service.get(ACCOUNT_ID)

        assertThat(result.primaryIndustry?.industryId).isEqualTo(10L)
        assertThat(result.primaryIndustry?.code).isEqualTo("4991")
        assertThat(result.toString()).doesNotContain("1234567891", "금속창호공사업")
        assertThatThrownBy { service.get(ACCOUNT_ID) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountBusinessConnectionErrorCode.NOT_FOUND)
            }
    }

    @Test
    fun `현재 연결의 나라장터 기본정보는 가입 profile 값과 확인 시각으로 전달된다`() {
        val profile =
            AccountBusinessConnectionCompanyProfileRecord(
                SignupCompanyBasicProfileLookupStatus.REGISTERED,
                "메이트건설",
                "대표자",
                "서울시",
                "상세주소",
                "02-0000-0000",
                NOW,
            )
        `when`(persistence.findCurrent(ACCOUNT_ID)).thenReturn(current(companyProfile = profile))

        val result = service.get(ACCOUNT_ID)

        assertThat(result.companyProfile.companyName).isEqualTo("메이트건설")
        assertThat(result.companyProfile.representativeName).isEqualTo("대표자")
        assertThat(result.companyProfile.baseAddress).isEqualTo("서울시")
        assertThat(result.companyProfile.detailAddress).isEqualTo("상세주소")
        assertThat(result.companyProfile.telephoneNumber).isEqualTo("02-0000-0000")
        assertThat(result.companyProfile.companyInformationCheckedAt).isEqualTo(NOW)
        assertThat(profile.lookupStatus).isEqualTo(SignupCompanyBasicProfileLookupStatus.REGISTERED)
        assertThat(profile.toString()).doesNotContain("메이트건설", "대표자", "서울시", "상세주소", "02-0000-0000")
    }

    @Test
    fun `현재 연결은 G2B step에 고정된 snapshot만 가입 profile 조회에 사용한다`() {
        val snapshotId = UUID.randomUUID()
        `when`(persistence.findCurrent(ACCOUNT_ID)).thenReturn(current(reportSnapshotId = snapshotId))

        val result = service.get(ACCOUNT_ID)

        verify(reportQuery).findPinned(BusinessNumber("1234567891"), snapshotId)
        assertThat(result.companyProfile.capability.assessmentYear).isNull()
    }

    @Test
    fun `지정한 연결 해제는 재요청을 허용하고 다른 연결이면 충돌을 반환한다`() {
        val connection = current().connection
        val command = ClearAccountBusinessConnectionPersistenceCommand(ACCOUNT_ID, NOW, connection.id)
        `when`(persistence.clearCurrent(command))
            .thenReturn(AccountBusinessConnectionClearOutcome.Cleared(connection))
            .thenReturn(AccountBusinessConnectionClearOutcome.NotConnected)
            .thenReturn(AccountBusinessConnectionClearOutcome.ActiveConnectionConflict)

        assertThatCode { service.clear(ACCOUNT_ID, connection.id) }.doesNotThrowAnyException()
        assertThatCode { service.clear(ACCOUNT_ID, connection.id) }.doesNotThrowAnyException()
        assertThatThrownBy { service.clear(ACCOUNT_ID, connection.id) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT)
            }
    }

    @Test
    fun `ID를 지정하지 않은 해제는 미연결 재요청을 허용하고 비활성 계정을 거부한다`() {
        `when`(persistence.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(ACCOUNT_ID, NOW)))
            .thenReturn(AccountBusinessConnectionClearOutcome.Cleared(current().connection))
            .thenReturn(AccountBusinessConnectionClearOutcome.NotConnected)
            .thenReturn(AccountBusinessConnectionClearOutcome.AccountNotActive)

        assertThatCode { service.clear(ACCOUNT_ID, null) }.doesNotThrowAnyException()
        assertThatCode { service.clear(ACCOUNT_ID, null) }.doesNotThrowAnyException()
        assertThatThrownBy { service.clear(ACCOUNT_ID, null) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
            }
    }

    private fun anyCreateCommand(): CreateAccountBusinessConnectionPersistenceCommand =
        org.mockito.ArgumentMatchers.any(CreateAccountBusinessConnectionPersistenceCommand::class.java) ?: placeholder()

    private fun placeholder(): CreateAccountBusinessConnectionPersistenceCommand =
        CreateAccountBusinessConnectionPersistenceCommand(
            connectionId = UUID.randomUUID(),
            enrichmentRunId = UUID.randomUUID(),
            enrichmentStepIds = stepIds(),
            accountId = ACCOUNT_ID,
            businessNumber = BusinessNumber("1234567891"),
            idempotencyKey = UUID.randomUUID(),
            requestDigest = CompanyOnboardingRequestDigester().digestNumberOnly(BusinessNumber("1234567891")),
            connectedAt = NOW,
        )

    private fun current(
        primaryIndustry: kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPrimaryIndustryRecord? =
            null,
        reportSnapshotId: UUID? = null,
        companyProfile: AccountBusinessConnectionCompanyProfileRecord? = null,
    ): AccountBusinessConnectionCurrentRecord =
        AccountBusinessConnectionCurrentRecord(
            AccountBusinessConnection(
                UUID.randomUUID(),
                ACCOUNT_ID,
                BusinessNumber("1234567891"),
                AccountBusinessConnectionStatus.ACTIVE,
                AccountBusinessConnectionSource.NUMBER_ONLY,
                NOW,
                null,
                null,
                null,
                NOW,
                NOW,
            ),
            BusinessIdentityStatus.UNVERIFIED,
            AccountBusinessConnectionEnrichmentStatus.PENDING,
            companyProfile,
            primaryIndustry,
            reportSnapshotId,
            runResult(),
        )

    private fun stepIds() = CompanyProfileEnrichmentPolicy.STEP_ORDER.associateWith { UUID.randomUUID() }

    private fun runResult() =
        CompanyProfileEnrichmentRunResult(
            UUID.randomUUID(),
            CompanyProfileEnrichmentTriggerType.SIGNUP,
            CompanyProfileEnrichmentRunStatus.PENDING,
            3,
            0,
            CompanyProfileEnrichmentPolicy.STEP_ORDER.map {
                CompanyProfileEnrichmentStepResult(it, CompanyProfileEnrichmentStepStatus.PENDING, 0, NOW, null)
            },
            null,
            null,
            NOW,
            NOW,
        )

    private companion object {
        const val ACCOUNT_ID = 42L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T01:00:00Z")
    }
}
