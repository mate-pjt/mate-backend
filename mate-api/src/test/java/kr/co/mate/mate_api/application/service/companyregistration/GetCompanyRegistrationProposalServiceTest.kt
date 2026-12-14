package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationConflictReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CurrentCompanyRegistrationContextQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CurrentCompanyRegistrationContextReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.FindCompanyRegistrationConflictQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyCertificationReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupRegisteredIndustryReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.VerifiedCompanyRegistrationQueryPort
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalId
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalIdentity
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalPrimaryIndustry
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalPublicInformation
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadSnapshot
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalRevision
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import kr.co.mate.mate_api.global.exception.AccountBusinessConnectionErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.math.BigDecimal
import java.util.UUID

class GetCompanyRegistrationProposalServiceTest {
    private val queryPort = mock(CompanyRegistrationProposalQueryPort::class.java)
    private val reportQueryPort = mock(SignupCompanyProfileReportQueryPort::class.java)
    private val conflictQueryPort = mock(CompanyRegistrationConflictQueryPort::class.java)
    private val verifiedCompanyQueryPort = mock(VerifiedCompanyRegistrationQueryPort::class.java)
    private val currentCompanyContextQueryPort = mock(CurrentCompanyRegistrationContextQueryPort::class.java)
    private val service =
        GetCompanyRegistrationProposalService(
            queryPort,
            reportQueryPort,
            SignupCompanyProfileResultFactory(),
            conflictQueryPort,
            verifiedCompanyQueryPort,
            currentCompanyContextQueryPort,
        )

    @Test
    fun `현재 제안은 yyyyMMdd identity와 유효한 주력 업종 한 건만 반환한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))

        val result = service.get(INPUT)

        assertThat(result.proposalId).isEqualTo(PROPOSAL_ID)
        assertThat(result.revision).isEqualTo(1)
        assertThat(result.documentId).isEqualTo(DOCUMENT_ID)
        assertThat(result.versionId).isEqualTo(VERSION_ID)
        assertThat(result.businessNumber).isEqualTo("1234567891")
        assertThat(result.representativeName).isEqualTo("테스트대표")
        assertThat(result.openingDate).isEqualTo("20200101")
        assertThat(result.primaryIndustry?.code).isEqualTo("4991")
        assertThat(result.primaryIndustry.toString()).doesNotContain("4991", "금속창호공사업")
        assertThat(result.primaryIndustrySelectionRequired).isFalse()
        assertThat(result.performanceLookupFailed).isFalse()
        verify(reportQueryPort).findLatest(BusinessNumber("1234567891"))
        assertThat(result.toString()).doesNotContain("1234567891", "테스트대표", "대전광역시", "02-0000-0000")
    }

    @Test
    fun `평가액이 없고 증명서 사업자번호의 가입 조회가 실패했으면 다시 올리기를 안내한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(null))
        `when`(reportQueryPort.hasFailedPerformanceLookup(ACCOUNT_ID, IDENTITY.businessNumber)).thenReturn(true)

        assertThat(service.get(INPUT).performanceLookupFailed).isTrue()
    }

    @Test
    fun `최신 보고서의 평가액이 있으면 과거 가입 조회 실패로 덮어쓰지 않는다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(null))
        val report =
            SignupCompanyProfileReportReadModel(
                amountKrw = BigDecimal("3470000000"),
                representativeLicenseStatus = SignupCompanyEvidenceStatus.NO,
                capabilitySourceSnapshotDate = null,
                certifications =
                    ProcurementCompanyCertificationType.entries.associateWith {
                        SignupCompanyCertificationReadModel(SignupCompanyEvidenceStatus.UNKNOWN, null)
                    },
            )
        `when`(reportQueryPort.findLatest(IDENTITY.businessNumber)).thenReturn(report)

        val result = service.get(INPUT)

        assertThat(result.performanceLookupFailed).isFalse()
        assertThat(result.companyProfile.capability.amountKrw).isEqualTo(report.amountKrw)
        verify(reportQueryPort, never()).hasFailedPerformanceLookup(ACCOUNT_ID, IDENTITY.businessNumber)
    }

    @Test
    fun `주력 업종이 현재 유효하지 않으면 제안은 유지하고 사용자 선택을 요구한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(null))

        val result = service.get(INPUT)

        assertThat(result.primaryIndustry).isNull()
        assertThat(result.primaryIndustrySelectionRequired).isTrue()
        assertThat(result.companyName).isEqualTo("(주)테스트건설")
    }

    @Test
    fun `나라장터 미등록이어도 증명서 회사명과 전체 주소를 유지하고 비교 객체는 반환하지 않는다`() {
        `when`(queryPort.findOwned(QUERY))
            .thenReturn(
                currentSnapshot(
                    null,
                    profile = CompanyRegistrationProposalProfile("(주)테스트건설", "서울특별시 테스트구", null, null),
                    publicInformation = null,
                ),
            )

        val result = service.get(INPUT)

        assertThat(result.companyName).isEqualTo("(주)테스트건설")
        assertThat(result.baseAddress).isEqualTo("서울특별시 테스트구")
        assertThat(result.detailAddress).isNull()
        assertThat(result.telephoneNumber).isNull()
        assertThat(result.companyProfile.telephoneNumberSource).isNull()
        assertThat(result.representativeName).isEqualTo("테스트대표")
        assertThat(result.publicInformationComparison).isNull()
    }

    @Test
    fun `나라장터 공개값 차이는 제한된 공백 정규화 후 안내용으로만 반환한다`() {
        `when`(queryPort.findOwned(QUERY))
            .thenReturn(
                currentSnapshot(
                    PRIMARY_INDUSTRY,
                    publicInformation = CompanyRegistrationProposalPublicInformation("(주)테스트건설", "대전광역시  테스트구"),
                ),
            )

        val result = service.get(INPUT)

        assertThat(result.publicInformationComparison?.source?.name).isEqualTo("NARA_COMPANY")
        assertThat(result.publicInformationComparison?.companyNameDiffers).isFalse()
        assertThat(result.publicInformationComparison?.businessAddressDiffers).isTrue()
        assertThat(result.companyName).isEqualTo("(주)테스트건설")
        assertThat(result.baseAddress).isEqualTo("서울특별시 테스트구")
        assertThat(result.companyProfile.companyInformationSource?.name)
            .isEqualTo("BUSINESS_REGISTRATION_CERTIFICATE")
        assertThat(result.companyProfile.telephoneNumberSource?.name).isEqualTo("NARA_COMPANY")
    }

    @Test
    fun `나라장터 회사명만 있으면 주소 비교를 false로 가장하지 않고 null로 둔다`() {
        `when`(queryPort.findOwned(QUERY))
            .thenReturn(
                currentSnapshot(
                    null,
                    publicInformation = CompanyRegistrationProposalPublicInformation("다른 회사", null),
                ),
            )

        val comparison = requireNotNull(service.get(INPUT).publicInformationComparison)

        assertThat(comparison.companyNameDiffers).isTrue()
        assertThat(comparison.businessAddressDiffers).isNull()
    }

    @Test
    fun `외부 인증자의 충돌 제안은 기존 회사 최소 정보와 두 선택만 반환한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(
            conflictQueryPort.find(
                FindCompanyRegistrationConflictQuery(ACCOUNT_ID, BusinessNumber("1234567891")),
            ),
        ).thenReturn(CompanyRegistrationConflictReadModel(91L, "기존 회사", null, false))

        val conflict = requireNotNull(service.get(INPUT).conflict)

        assertThat(conflict.currentCompanyIndustrySelectionAllowed).isFalse()
        verify(reportQueryPort, never()).findCurrentCompanyIndustries(ACCOUNT_ID, 91L, IDENTITY.businessNumber)
        assertThat(conflict.existingCompanyId).isEqualTo(91L)
        assertThat(conflict.existingCompanyName).isEqualTo("기존 회사")
        assertThat(conflict.allowedChoices).containsExactlyInAnyOrderElementsOf(CompanyRegistrationConflictChoice.entries)
        assertThat(conflict.toString()).doesNotContain("1234567891", "테스트대표")
    }

    @Test
    fun `이미 인증된 회사가 있으면 추가 등록 입력 전에 기존 회사 소속 신청으로 보낸다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(verifiedCompanyQueryPort.exists(BusinessNumber("1234567891"))).thenReturn(true)

        assertThatThrownBy { service.get(INPUT) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountBusinessConnectionErrorCode.COMPANY_ALREADY_VERIFIED)
            }
    }

    @Test
    fun `현재 인증 회사와 증명서 번호가 같고 대상도 인증됐으면 현재 소속 오류를 먼저 반환한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID))
            .thenReturn(
                currentCompanyContext(
                    businessNumber = "1234567891",
                    verificationStatus = CompanyVerificationStatus.VERIFIED,
                ),
            )
        `when`(verifiedCompanyQueryPort.exists(BusinessNumber("1234567891"))).thenReturn(true)

        assertThatThrownBy { service.get(INPUT) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            }
        verify(verifiedCompanyQueryPort, never()).exists(BusinessNumber("1234567891"))
    }

    @Test
    fun `현재 회사가 없으면 번호 정정 확인 없이 기존 등록 제안을 반환한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))

        val result = service.get(INPUT)

        assertThat(result.businessNumberCorrection).isNull()
        assertThat(result.conflict).isNull()
    }

    @Test
    fun `현재 미인증 회사와 증명서 번호가 같으면 기존 회사 재사용 선택을 유지한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID))
            .thenReturn(currentCompanyContext("1234567891"))
        `when`(
            conflictQueryPort.find(
                FindCompanyRegistrationConflictQuery(ACCOUNT_ID, BusinessNumber("1234567891")),
            ),
        ).thenReturn(CompanyRegistrationConflictReadModel(77L, "현재 미인증 회사", 77L, true))

        val result = service.get(INPUT)

        assertThat(result.businessNumberCorrection).isNull()
        val conflict = requireNotNull(result.conflict)
        assertThat(conflict.allowedChoices).containsExactly(CompanyRegistrationConflictChoice.REUSE_EXISTING)
        assertThat(conflict.currentCompanyIndustrySelectionAllowed).isFalse()
        verify(reportQueryPort, never()).findCurrentCompanyIndustries(ACCOUNT_ID, 77L, IDENTITY.businessNumber)
    }

    @Test
    fun `현재 회사 인증에 쓸 회사 업종 자료가 없으면 본인의 가입 조회 업종을 반환한다`() {
        val current = currentCompanyContext("1234567891").copy(canEditCompanyInformation = true)
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID)).thenReturn(current)
        `when`(conflictQueryPort.find(FindCompanyRegistrationConflictQuery(ACCOUNT_ID, current.businessNumber)))
            .thenReturn(CompanyRegistrationConflictReadModel(77L, "현재 미인증 회사", 77L, true))
        `when`(reportQueryPort.findCurrentCompanyIndustries(ACCOUNT_ID, current.companyId, current.businessNumber))
            .thenReturn(emptyList())
        `when`(reportQueryPort.findRegisteredIndustries(ACCOUNT_ID, current.businessNumber))
            .thenReturn(listOf(SignupRegisteredIndustryReadModel(91L, "1440", "토공사업")))

        val result = service.get(INPUT)

        assertThat(requireNotNull(result.conflict).currentCompanyIndustrySelectionAllowed).isTrue()
        assertThat(result.companyProfile.registeredIndustries.map { it.code }).containsExactly("1440")
    }

    @Test
    fun `현재 미인증 회사와 증명서 번호가 다르면 두 번호와 정정 선택만 반환한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID))
            .thenReturn(currentCompanyContext("0987654321"))

        val correction = requireNotNull(service.get(INPUT).businessNumberCorrection)

        assertThat(correction.currentCompanyId).isEqualTo(77L)
        assertThat(correction.currentCompanyName).isEqualTo("현재 미인증 회사")
        assertThat(correction.currentBusinessNumber).isEqualTo("0987654321")
        assertThat(correction.certificateBusinessNumber).isEqualTo("1234567891")
        assertThat(correction.decisionRequired).isTrue()
        assertThat(correction.allowedChoices)
            .containsExactly(CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED)
    }

    @Test
    fun `증명서 번호를 다른 미인증 회사가 점유하면 빈 충돌 선택 대신 현재 회사 충돌로 차단한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID))
            .thenReturn(currentCompanyContext("0987654321"))
        `when`(
            conflictQueryPort.find(
                FindCompanyRegistrationConflictQuery(ACCOUNT_ID, BusinessNumber("1234567891")),
            ),
        ).thenReturn(CompanyRegistrationConflictReadModel(91L, "대상 번호 회사", 77L, true))

        assertThatThrownBy { service.get(INPUT) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            }
    }

    @Test
    fun `현재 회사가 인증 회사이면 다른 번호 정정 정보를 노출하지 않는다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID))
            .thenReturn(
                currentCompanyContext(
                    businessNumber = "0987654321",
                    verificationStatus = CompanyVerificationStatus.VERIFIED,
                ),
            )

        assertThatThrownBy { service.get(INPUT) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AccountBusinessConnectionErrorCode.ACCOUNT_ALREADY_HAS_COMPANY)
            }
    }

    @Test
    fun `현재 미인증 회사의 문서관리 권한이 없으면 번호 정정을 차단한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(currentSnapshot(PRIMARY_INDUSTRY))
        `when`(currentCompanyContextQueryPort.find(ACCOUNT_ID))
            .thenReturn(currentCompanyContext("0987654321", canManageVerification = false))

        assertThatThrownBy { service.get(INPUT) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            }
    }

    @Test
    fun `미존재 타 owner soft-deleted masking 결과는 공통 404로 변환한다`() {
        `when`(queryPort.findOwned(QUERY)).thenReturn(null)

        assertError(CompanyRegistrationProposalErrorCode.NOT_FOUND)
    }

    @Test
    fun `current 관계가 stale이면 계획의 NOT_READY 409로 변환한다`() {
        `when`(queryPort.findOwned(QUERY))
            .thenReturn(
                CompanyRegistrationProposalReadSnapshot(
                    CompanyRegistrationProposalId(PROPOSAL_ID),
                    CompanyRegistrationProposalRevision(1),
                    DOCUMENT_ID,
                    VERSION_ID,
                    CompanyRegistrationProposalReadState.STALE,
                    IDENTITY,
                    PROFILE,
                    PRIMARY_INDUSTRY,
                ),
            )

        assertError(CompanyRegistrationProposalErrorCode.NOT_READY)
        assertThat(CompanyRegistrationProposalErrorCode.NOT_READY.code)
            .isEqualTo("COMPANY_REGISTRATION_PROPOSAL_NOT_READY")
    }

    private fun currentSnapshot(
        primaryIndustry: CompanyRegistrationProposalPrimaryIndustry?,
        profile: CompanyRegistrationProposalProfile = PROFILE,
        publicInformation: CompanyRegistrationProposalPublicInformation? = PUBLIC_INFORMATION,
    ): CompanyRegistrationProposalReadSnapshot =
        CompanyRegistrationProposalReadSnapshot(
            CompanyRegistrationProposalId(PROPOSAL_ID),
            CompanyRegistrationProposalRevision(1),
            DOCUMENT_ID,
            VERSION_ID,
            CompanyRegistrationProposalReadState.CURRENT,
            IDENTITY,
            profile,
            primaryIndustry,
            publicInformation,
        )

    private fun assertError(expected: CompanyRegistrationProposalErrorCode) {
        assertThatThrownBy { service.get(INPUT) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode).isEqualTo(expected) }
    }

    private fun currentCompanyContext(
        businessNumber: String,
        verificationStatus: CompanyVerificationStatus = CompanyVerificationStatus.UNVERIFIED,
        canManageVerification: Boolean = true,
    ) = CurrentCompanyRegistrationContextReadModel(
        companyId = 77L,
        companyName = "현재 미인증 회사",
        businessNumber = BusinessNumber(businessNumber),
        verificationStatus = verificationStatus,
        canManageVerification = canManageVerification,
        hasRegistrationHistory = false,
    )

    private companion object {
        const val ACCOUNT_ID = 42L
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000063")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000063")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000063")
        val INPUT = GetCompanyRegistrationProposalQuery(ACCOUNT_ID, PROPOSAL_ID)
        val QUERY = FindOwnedCompanyRegistrationProposalQuery(ACCOUNT_ID, PROPOSAL_ID)
        val IDENTITY = CompanyRegistrationProposalIdentity(BusinessNumber("1234567891"), "테스트대표", "20200101")
        val PROFILE =
            CompanyRegistrationProposalProfile(
                "(주)테스트건설",
                "서울특별시 테스트구",
                null,
                "02-0000-0000",
            )
        val PUBLIC_INFORMATION = CompanyRegistrationProposalPublicInformation("(주)테스트건설", "서울특별시 테스트구")
        val PRIMARY_INDUSTRY = CompanyRegistrationProposalPrimaryIndustry("4991", "금속창호공사업")
    }
}
