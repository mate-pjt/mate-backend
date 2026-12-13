package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.RegisterVerifiedCompanyCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualCapability
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPosition
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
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
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class RegisterVerifiedCompanyServiceTest {
    private val persistence = mock(CompanyRegistrationPersistencePort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-08-26T00:00:00Z"), ZoneOffset.UTC)
    private val manualProfileWriter = mock(CompanyRegistrationManualProfileWriter::class.java)
    private val service =
        RegisterVerifiedCompanyService(
            persistence,
            CompanyOnboardingRequestDigester(),
            clock,
            manualProfileWriter,
        )

    @Test
    fun `수기 값이 있으면 저장 단계에 포함 여부와 업종을 넘기고 첫 등록에서만 수기 값을 쓴다`() {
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

        service.register(command(manualProfile = MANUAL_PROFILE))

        val captor = ArgumentCaptor.forClass(RegisterVerifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholder())
        assertThat(captor.value.manualProfileIncluded).isTrue()
        assertThat(captor.value.manualCapabilityIndustryId).isEqualTo(7L)
        verify(manualProfileWriter).write(ACCOUNT_ID, 11L, MANUAL_PROFILE)
    }

    @Test
    fun `같은 key 재요청이면 수기 값을 다시 쓰지 않는다`() {
        val replayed =
            CompanyRegistrationPersistenceOutcome.Registered(
                11L,
                22L,
                true,
                33L,
                "대표자",
                true,
                CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                CompanyRegistrationMode.CREATED,
            )
        `when`(persistence.register(anyPersistenceCommand())).thenReturn(replayed)

        service.register(command(manualProfile = MANUAL_PROFILE))

        verifyNoInteractions(manualProfileWriter)
    }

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
        assertThat(saved.telephoneNumber).isEqualTo("02-0000-0000")
        assertThat(saved.requestedPrimaryIndustryCode.value).isEqualTo("4991")
        assertThat(saved.preferredBidNoticeAmountRange)
            .isEqualTo(PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION)
        assertThat(saved.toString()).doesNotContain("테스트건설", "대전광역시", "4991")
        assertThat(result.companyId).isEqualTo(11L)
        assertThat(result.membershipId).isEqualTo(22L)
        assertThat(result.role).isEqualTo(CompanyRole.ADMIN)
        assertThat(result.documentStatus).isEqualTo(CompanyDocumentVersionStatus.VERIFIED)
        assertThat(saved.positionSelection).isEqualTo(CompanyRegistrationPositionSelection(true, CompanyPositionName.representative()))
        assertThat(saved.conflictProtectionDueAt).isNull()
        assertThat(saved.businessNumberCorrectionChoice).isNull()
    }

    @Test
    fun `현재 회사 인증은 회사 번호와 직급 유지 의도를 요청 비교에 반영한다`() {
        `when`(persistence.register(anyPersistenceCommand())).thenReturn(CompanyRegistrationPersistenceOutcome.StateConflict)
        val reuse = CompanyRegistrationConflictChoice.REUSE_EXISTING
        val requests =
            listOf(
                command(representative = null, conflictChoice = reuse, verifyCurrentCompanyId = 11),
                command(representative = null, conflictChoice = reuse, verifyCurrentCompanyId = 12),
                command(representative = true, conflictChoice = reuse),
            )
        requests.forEach { request ->
            assertThatThrownBy { service.register(request) }.isInstanceOf(MateException::class.java)
        }

        val captor = ArgumentCaptor.forClass(RegisterVerifiedCompanyPersistenceCommand::class.java)
        verify(persistence, org.mockito.Mockito.times(3)).register(captor.capture() ?: placeholder())
        assertThat(captor.allValues.first().positionSelection).isEqualTo(CompanyRegistrationPosition.KeepCurrent(11))
        assertThat(captor.allValues.map { it.requestDigest }).doesNotHaveDuplicates()
    }

    @Test
    fun `현재 회사 인증과 직급 선택은 서로 섞거나 둘 다 생략할 수 없다`() {
        val reuse = CompanyRegistrationConflictChoice.REUSE_EXISTING
        val invalid =
            listOf(
                command(representative = null),
                command(representative = null, conflictChoice = reuse),
                command(representative = null, verifyCurrentCompanyId = 11),
                command(
                    representative = null,
                    conflictChoice = CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED,
                    verifyCurrentCompanyId = 11,
                ),
                command(representative = null, conflictChoice = reuse, verifyCurrentCompanyId = 0),
                command(representative = false, conflictChoice = reuse, verifyCurrentCompanyId = 11),
                command(representative = true, conflictChoice = reuse, verifyCurrentCompanyId = 11),
                command(representative = null, positionName = "매니저", conflictChoice = reuse, verifyCurrentCompanyId = 11),
                command(
                    representative = null,
                    conflictChoice = reuse,
                    verifyCurrentCompanyId = 11,
                    correctionChoice = CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )

        invalid.forEach { request ->
            assertThatThrownBy { service.register(request) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        verifyNoInteractions(persistence)
    }

    @Test
    fun `두 선택은 저장 단계가 상황을 구분할 수 있도록 그대로 전달한다`() {
        `when`(persistence.register(anyPersistenceCommand()))
            .thenReturn(CompanyRegistrationPersistenceOutcome.RegistrationChoicesMutuallyExclusive)

        assertThatThrownBy {
            service.register(
                command(
                    conflictChoice = CompanyRegistrationConflictChoice.REUSE_EXISTING,
                    correctionChoice =
                        CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED,
                ),
            )
        }.isInstanceOf(MateException::class.java)

        val captor = ArgumentCaptor.forClass(RegisterVerifiedCompanyPersistenceCommand::class.java)
        verify(persistence).register(captor.capture() ?: placeholder())
        assertThat(captor.value.conflictChoice).isEqualTo(CompanyRegistrationConflictChoice.REUSE_EXISTING)
        assertThat(captor.value.businessNumberCorrectionChoice)
            .isEqualTo(CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED)
    }

    @Test
    fun `외부 회사 생성 가능성이 있는 두 선택에 주입 시계 기준 보호 기한을 전달한다`() {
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
        assertThat(captor.allValues[1].conflictProtectionDueAt).isEqualTo(captor.allValues[0].conflictProtectionDueAt)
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
                CompanyRegistrationPersistenceOutcome.IndustryLimitExceeded to
                    CompanyRegistrationErrorCode.INDUSTRY_LIMIT_EXCEEDED,
                CompanyRegistrationPersistenceOutcome.IdempotencyConflict to
                    CompanyRegistrationErrorCode.IDEMPOTENCY_CONFLICT,
                CompanyRegistrationPersistenceOutcome.ConflictChoiceRequired to
                    CompanyMergeErrorCode.CONFLICT_CHOICE_REQUIRED,
                CompanyRegistrationPersistenceOutcome.ConflictChoiceNotAllowed to
                    CompanyMergeErrorCode.CONFLICT_CHOICE_NOT_ALLOWED,
                CompanyRegistrationPersistenceOutcome.RegistrationChoicesMutuallyExclusive to
                    CompanyRegistrationErrorCode.REGISTRATION_CHOICES_MUTUALLY_EXCLUSIVE,
                CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceRequired to
                    CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CHOICE_REQUIRED,
                CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceNotAllowed to
                    CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CHOICE_NOT_ALLOWED,
                CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict to
                    CompanyRegistrationErrorCode.BUSINESS_NUMBER_CORRECTION_CONFLICT,
            )

        scenarios.forEach { (outcome, expectedError) ->
            assertOutcome(outcome, expectedError)
        }
    }

    @Test
    fun `revision 전화번호 업종 입력의 도메인 위반은 INVALID_INPUT으로 통일한다`() {
        val invalidCommands =
            listOf(
                command(proposalRevision = 0),
                command(telephoneNumber = "1".repeat(31)),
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
        telephoneNumber: String? = " 02-0000-0000 ",
        primaryIndustryCode: String = " 4991 ",
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange? = null,
        representative: Boolean? = true,
        verifyCurrentCompanyId: Long? = null,
        positionName: String? = null,
        conflictChoice: CompanyRegistrationConflictChoice? = null,
        correctionChoice: CompanyRegistrationBusinessNumberCorrectionChoice? = null,
        manualProfile: CompanyRegistrationManualProfile? = null,
    ): RegisterVerifiedCompanyCommand =
        RegisterVerifiedCompanyCommand(
            accountId = ACCOUNT_ID,
            idempotencyKey = IDEMPOTENCY_KEY,
            proposalId = PROPOSAL_ID,
            proposalRevision = proposalRevision,
            documentId = DOCUMENT_ID,
            versionId = VERSION_ID,
            telephoneNumber = telephoneNumber,
            primaryIndustryCode = primaryIndustryCode,
            preferredBidNoticeAmountRange = preferredBidNoticeAmountRange,
            representative = representative,
            verifyCurrentCompanyId = verifyCurrentCompanyId,
            positionName = positionName,
            conflictChoice = conflictChoice,
            businessNumberCorrectionChoice = correctionChoice,
            manualProfile = manualProfile,
        )

    private fun anyPersistenceCommand(): RegisterVerifiedCompanyPersistenceCommand =
        org.mockito.ArgumentMatchers.any(RegisterVerifiedCompanyPersistenceCommand::class.java) ?: placeholder()

    private fun placeholder(): RegisterVerifiedCompanyPersistenceCommand {
        val input = command()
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
                input.telephoneNumber?.trim(),
                code,
                input.preferredBidNoticeAmountRange,
                positionSelection,
            ),
            proposalId,
            revision,
            DOCUMENT_ID,
            VERSION_ID,
            input.telephoneNumber?.trim(),
            code,
            input.preferredBidNoticeAmountRange,
            positionSelection,
        )
    }

    private companion object {
        val MANUAL_PROFILE =
            CompanyRegistrationManualProfile(
                CompanyRegistrationManualCapability(7L, "금속창호공사업", BigDecimal("1500000000"), null, null),
                emptyMap(),
            )
        const val ACCOUNT_ID = 42L
        val IDEMPOTENCY_KEY: UUID = UUID.fromString("00000000-0000-0000-0000-000000000064")
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000064")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000064")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000064")
    }
}
