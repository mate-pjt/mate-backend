package kr.co.mate.mate_api.application.service.companyregistration

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationLicenseWritePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationManualProfile
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/**
 * 가입 등록 요청에 함께 온 수기 시공능력평가·대표 면허·공공 인증 값을 방금 등록한 회사에 저장한다.
 * 회사 프로필 수기 API와 같은 use case를 호출하므로 값 검증, 업종 확인, 중복 판단, 편집 권한 검사가 모두 같다.
 * 호출자의 등록 transaction 안에서 실행해야 하며, 여기서 난 예외는 회사 등록까지 함께 되돌린다.
 */
@Component
class CompanyRegistrationManualProfileWriter(
    private val createCapability: CreateCompanyCapabilityAssessmentUseCase,
    private val updateCertification: UpdateCompanyPublicCertificationUseCase,
    private val certificationReadPort: CompanyPublicCertificationReadPort,
    private val authorization: CompanyAuthorizationUseCase,
    private val licenseWritePort: CompanyRegistrationLicenseWritePort,
) {
    /**
     * 수기 값을 회사에 저장한다. 같은 transaction이라 방금 만든 최초 소속이 보여 편집 권한 검사를 통과한다.
     * 인증은 가입자가 현재 version을 알 수 없으므로 지금 저장된 active version을 기준으로 덮어쓴다(없으면 0).
     * 값 오류(400), 업종 없음(404), 같은 평가 항목 중복(409), 편집 권한 없음처럼 수기 API와 같은 실패를 그대로 던지며,
     * 그러면 호출자의 transaction 전체가 되돌아간다.
     *
     * @param accountId 등록한 계정. 수기 값의 확정자로 기록한다.
     * @param companyId 등록 결과 회사 ID
     * @param profile 등록 요청에 함께 온 수기 값
     */
    fun write(
        accountId: Long,
        companyId: Long,
        profile: CompanyRegistrationManualProfile,
    ) {
        // 등록 트랜잭션이 생성하거나 잠근 회사에만 기록한다. 기존 평가와 원본 금액에는 손대지 않는다.
        profile.representativeLicense?.let { answer ->
            authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)
            if (!licenseWritePort.save(companyId, answer)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        }
        profile.constructionCapability?.let { capability ->
            createCapability.create(
                CreateCompanyCapabilityAssessmentCommand(
                    accountId,
                    companyId,
                    capability.industryId,
                    capability.assessmentSubjectName,
                    capability.amountKrw,
                    capability.assessmentYear,
                    capability.representativeLicense,
                ),
            )
        }
        if (profile.publicCertifications.isEmpty()) return
        val activeVersions =
            certificationReadPort
                .findActive(companyId, ProcurementCompanyCertificationType.entries.size)
                .associate { it.type to it.version }
        profile.publicCertifications.forEach { (type, value) ->
            updateCertification.update(
                UpdateCompanyPublicCertificationCommand(accountId, companyId, type, value, activeVersions[type] ?: 0L),
            )
        }
    }
}
