package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionCandidate
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class RegisterVerifiedCompanyServiceTest {
    private val persistence = mock(CompanyRegistrationPersistencePort::class.java)
    private val regionResolver =
        CompanyAddressRegionResolver(
            CompanyRegionLookupPort { _, _ ->
                listOf(CompanyAddressRegionCandidate(REGION_ID, 2, "서울특별시 테스트구"))
            },
            Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC),
        )
    private val clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    private val service = RegisterVerifiedCompanyService(persistence, CompanyOnboardingRequestDigester(), regionResolver, clock)

    @Test
    fun `확인 payload를 정규화하고 공식 identity 없이 persistence command를 만든다`() {
        `when`(persistence.register(anyPersistenceCommand()))
            .thenReturn(
                CompanyRegistrationPersistenceOutcome.Registered(
                    11L,
                    22L,
                    false,
                    33L,
                    "대표자",
                    true,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    CompanyRegistrationMode.CREATED,
                ),
            )

        val result =
            service.register(
                command(preferredBidNoticeAmountRange = PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION),
            )

        val captor = ArgumentCaptor.forClass(RegisterVerifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholder())
        val saved = captor.value
        assertThat(saved.confirmedProfile.companyName).isEqualTo("(주)테스트건설")
        assertThat(saved.confirmedProfile.baseAddress).isEqualTo("서울특별시 테스트구")
        assertThat(saved.confirmedProfile.detailAddress).isNull()
        assertThat(saved.confirmedProfile.telephoneNumber).isEqualTo("02-0000-0000")
        assertThat(saved.regionId).isEqualTo(REGION_ID)
        assertThat(saved.requestedPrimaryIndustryCode.value).isEqualTo("4991")
        assertThat(saved.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION)
        assertThat(saved.toString()).doesNotContain("테스트건설", "대전광역시", "4991")
        assertThat(result.companyId).isEqualTo(11L)
        assertThat(result.membershipId).isEqualTo(22L)
        assertThat(result.role).isEqualTo(CompanyRole.ADMIN)
        assertThat(result.documentStatus).isEqualTo(CompanyDocumentVersionStatus.VERIFIED)
        assertThat(saved.positionSelection.representative).isTrue()
        assertThat(saved.positionSelection.positionName.value).isEqualTo("대표자")
        assertThat(saved.conflictProtectionDueAt).isNull()
    }

    @Test
    fun `새 인증 회사 선택에만 주입 시계 기준 7일 보호 기한을 전달한다`() {
        val registered =
            CompanyRegistrationPersistenceOutcome.Registered(
                11L,
                22L,
                false,
                33L,
                "대표자",
                true,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                CompanyRegistrationMode.CREATED,
            )
        `when`(persistence.register(anyPersistenceCommand())).thenReturn(registered)

        service.register(command(conflictChoice = CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED))
        service.register(command(conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING))

        val captor = ArgumentCaptor.forClass(RegisterVerifiedCompanyPersistenceCommand::class.java)
        verify(persistence, org.mockito.Mockito.times(2)).register(captor.capture() ?: placeholder())
        assertThat(captor.allValues[0].conflictProtectionDueAt)
            .isEqualTo(
                java.time.OffsetDateTime
                    .parse("2026-08-26T00:00:00Z")
                    .plusDays(7),
            )
        assertThat(captor.allValues[1].conflictProtectionDueAt).isNull()
    }

    @Test
    fun `비활성 Account는 인증 전용 403 오류로 변환한다`() {
        `when`(persistence.register(anyPersistenceCommand()))
            .thenReturn(CompanyRegistrationPersistenceOutcome.AccountNotActive)

        assertThatThrownBy { service.register(command()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            }
    }

    @Test
    fun `revision과 state 충돌은 모두 proposal NOT_READY로 숨긴다`() {
        `when`(persistence.register(anyPersistenceCommand()))
            .thenReturn(CompanyRegistrationPersistenceOutcome.ProposalRevisionConflict)
            .thenReturn(CompanyRegistrationPersistenceOutcome.StateConflict)

        repeat(2) {
            assertThatThrownBy { service.register(command()) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(CompanyRegistrationProposalErrorCode.NOT_READY)
                }
        }
    }

    @Test
    fun `persistence 거부 결과는 각 공개 오류 계약으로 변환한다`() {
        val scenarios =
            listOf(
                CompanyRegistrationPersistenceOutcome.NotFound to CompanyRegistrationProposalErrorCode.NOT_FOUND,
                CompanyRegistrationPersistenceOutcome.ProposalNotReady to CompanyRegistrationProposalErrorCode.NOT_READY,
                CompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany to
                    AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY,
                CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified to
                    AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED,
                CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict to
                    AccountBusinessConnectionErrorCode.CONNECTION_CONFLICT,
                CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch to
                    CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_MISMATCH,
                CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive to
                    CompanyRegistrationErrorCode.PRIMARY_INDUSTRY_NOT_AVAILABLE,
                CompanyRegistrationPersistenceOutcome.IdempotencyConflict to
                    CompanyRegistrationErrorCode.IDEMPOTENCY_CONFLICT,
                CompanyRegistrationPersistenceOutcome.ConflictChoiceRequired to
                    CompanyMergeErrorCode.CONFLICT_CHOICE_REQUIRED,
                CompanyRegistrationPersistenceOutcome.ConflictChoiceNotAllowed to
                    CompanyMergeErrorCode.CONFLICT_CHOICE_NOT_ALLOWED,
            )

        scenarios.forEach { (outcome, expectedError) ->
            assertOutcome(outcome, expectedError)
        }
    }

    @Test
    fun `revision profile 업종 입력의 도메인 위반은 INVALID_INPUT으로 통일한다`() {
        val invalidCommands =
            listOf(
                command(proposalRevision = 0),
                command(companyName = "   "),
                command(primaryIndustryCode = "   "),
                command(representative = true, positionName = "사원"),
                command(representative = false, positionName = null),
                command(representative = false, positionName = "대표자"),
            )

        invalidCommands.forEach { invalidCommand ->
            assertThatThrownBy { service.register(invalidCommand) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    private fun assertOutcome(
        outcome: CompanyRegistrationPersistenceOutcome,
        expectedError: ErrorCode,
    ) {
        `when`(persistence.register(anyPersistenceCommand())).thenReturn(outcome)

        assertThatThrownBy { service.register(command()) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(expectedError)
            }
    }

    private fun command(
        proposalRevision: Int = 1,
        companyName: String = "  (주)테스트건설  ",
        primaryIndustryCode: String = " 4991 ",
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange? = null,
        representative: Boolean = true,
        positionName: String? = null,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
    ): RegisterVerifiedCompanyCommand =
        RegisterVerifiedCompanyCommand(
            accountId = ACCOUNT_ID,
            idempotencyKey = IDEMPOTENCY_KEY,
            proposalId = PROPOSAL_ID,
            proposalRevision = proposalRevision,
            documentId = DOCUMENT_ID,
            versionId = VERSION_ID,
            companyName = companyName,
            baseAddress = " 서울특별시 테스트구 ",
            detailAddress = "   ",
            telephoneNumber = " 02-0000-0000 ",
            primaryIndustryCode = primaryIndustryCode,
            preferredBidNoticeAmountRange = preferredBidNoticeAmountRange,
            representative = representative,
            positionName = positionName,
            conflictChoice = conflictChoice,
        )

    private fun anyPersistenceCommand(): RegisterVerifiedCompanyPersistenceCommand =
        org.mockito.ArgumentMatchers.any(RegisterVerifiedCompanyPersistenceCommand::class.java) ?: placeholder()

    private fun placeholder(): RegisterVerifiedCompanyPersistenceCommand {
        val input = command()
        val profile =
            kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile(
                input.companyName,
                input.baseAddress,
                input.detailAddress,
                input.telephoneNumber,
            )
        val proposalId =
            kr.co.mate.mate_api.domain.companyregistration
                .CompanyRegistrationProposalId(input.proposalId)
        val revision =
            kr.co.mate.mate_api.domain.companyregistration
                .CompanyRegistrationProposalRevision(1)
        val code =
            kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryCode
                .of("4991")
        val positionSelection =
            kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection(
                representative = true,
                positionName = CompanyPositionName.representative(),
            )
        return RegisterVerifiedCompanyPersistenceCommand(
            ACCOUNT_ID,
            IDEMPOTENCY_KEY,
            CompanyOnboardingRequestDigester().digestRegistration(
                proposalId,
                revision,
                DOCUMENT_ID,
                VERSION_ID,
                profile,
                code,
                input.preferredBidNoticeAmountRange,
                positionSelection,
            ),
            proposalId,
            revision,
            DOCUMENT_ID,
            VERSION_ID,
            profile,
            REGION_ID,
            code,
            input.preferredBidNoticeAmountRange,
            positionSelection,
        )
    }

    private companion object {
        const val ACCOUNT_ID = 42L
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("00000000-0000-0000-0000-000000000064")
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000064")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000064")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000064")
        const val REGION_ID = 11680L
    }
}
