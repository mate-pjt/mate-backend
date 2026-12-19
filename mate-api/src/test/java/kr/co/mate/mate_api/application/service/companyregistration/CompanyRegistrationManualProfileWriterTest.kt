package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationLicenseWritePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions

class CompanyRegistrationManualProfileWriterTest {
    @Test
    fun `회사 정보 편집 권한이 없으면 금액 없는 면허 답변도 저장하지 않는다`() {
        val authorization = RecordingCompanyAuthorization(22L, denied = true)
        val licenses = mock(CompanyRegistrationLicenseWritePort::class.java)
        val writer =
            CompanyRegistrationManualProfileWriter(
                mock(CreateCompanyCapabilityAssessmentUseCase::class.java),
                mock(UpdateCompanyPublicCertificationUseCase::class.java),
                mock(CompanyPublicCertificationReadPort::class.java),
                authorization,
                licenses,
            )

        assertThrows<MateException> { writer.write(11L, 22L, CompanyRegistrationManualProfile(null, emptyMap(), true)) }

        assertThat(authorization.calls.single())
            .isEqualTo(RecordingCompanyAuthorization.Call(11L, 22L, CompanyPermission.COMPANY_INFORMATION_EDIT))
        verifyNoInteractions(licenses)
    }
}
