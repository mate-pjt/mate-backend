package kr.co.mate.mate_api.application.service.companyprofile.basic

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileResult
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationUseCase
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdateOutcome
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicInformationUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoViewUrlPort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyBasicInformationPersistenceCommand
import kr.co.mate.mate_api.application.service.companyprofile.query.toBasicProfileResult
import kr.co.mate.mate_api.application.service.companyregistration.CompanyAddressRegionResolver
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationEdit
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/** 회사 기본 정보 편집 권한, 입력 검증, 지역 재계산과 한 번의 저장 transaction을 조정한다. */
@Service
class CompanyBasicInformationUpdateService(
    private val authorization: CompanyAuthorizationUseCase,
    private val companyLocks: CompanyMutationLockPort,
    private val updatePort: CompanyBasicInformationUpdatePort,
    private val readPort: CompanyBasicProfileReadPort,
    private val viewUrls: CompanyProfilePhotoViewUrlPort,
    private val regionResolver: CompanyAddressRegionResolver,
    private val clock: Clock,
) : UpdateCompanyBasicInformationUseCase {
    /** 저장과 재조회를 한 transaction으로 묶어 실패하면 업종·주소·개업일 중 어느 것도 바뀌지 않게 한다. */
    @Transactional
    override fun update(command: UpdateCompanyBasicInformationCommand): CompanyBasicProfileResult {
        // 권한 없는 사용자가 남의 회사 행을 잠그거나 회사가 있는지 알아내지 못하게 잠그기 전에 먼저 권한을 본다.
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)
        if (!companyLocks.lockCompany(command.companyId)) throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)

        // 잠금을 기다리는 동안 권한이 회수되거나 회사 합치기가 시작됐을 수 있어 잠금 뒤 다시 확인한다.
        // 다른 회사의 입력 오류를 알려 주지 않도록 입력 검증보다 먼저 한다.
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)

        // 업종 개수·대표 업종·주소·개업일 규칙을 저장 전에 확인한다.
        val changedAt = OffsetDateTime.now(clock)
        val edit = validatedEdit(command, LocalDate.now(clock))

        // 입찰공고 지역 필터가 새 주소를 따르도록 기본 주소로 지역을 다시 계산해 함께 저장한다.
        val outcome =
            updatePort.update(
                UpdateCompanyBasicInformationPersistenceCommand(
                    companyId = command.companyId,
                    accountId = command.accountId,
                    edit = edit,
                    regionId = regionResolver.resolve(edit.address?.baseAddress),
                    changedAt = changedAt,
                ),
            )
        when (outcome) {
            CompanyBasicInformationUpdateOutcome.Updated -> Unit
            CompanyBasicInformationUpdateOutcome.CompanyNotFound -> throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
            CompanyBasicInformationUpdateOutcome.UnknownIndustryCode ->
                throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "선택할 수 없는 업종이 포함되어 있습니다.")
            CompanyBasicInformationUpdateOutcome.OpeningDateRequired ->
                throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "인증된 회사는 개업일을 비울 수 없습니다.")
            CompanyBasicInformationUpdateOutcome.OpeningDateNotAllowed ->
                throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "인증 전 회사는 개업일을 저장할 수 없습니다. 사업자 인증 뒤 입력해 주세요.")
        }

        // 화면이 다시 조회하지 않아도 되도록 저장된 값을 같은 transaction에서 다시 읽어 돌려준다.
        val stored = readPort.findActive(command.companyId) ?: throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        return stored.toBasicProfileResult(viewUrls)
    }

    /** 도메인 규칙 위반을 원래 입력값 없이 400 업무 오류로 바꾼다. */
    private fun validatedEdit(
        command: UpdateCompanyBasicInformationCommand,
        today: LocalDate,
    ): CompanyBasicInformationEdit =
        try {
            CompanyBasicInformationEdit.of(
                rawIndustryCodes = command.rawIndustryCodes,
                rawPrimaryIndustryCode = command.rawPrimaryIndustryCode,
                rawAddress = command.rawAddress,
                openingDate = command.openingDate,
                today = today,
            )
        } catch (error: IllegalArgumentException) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, error.message ?: "회사 기본 정보 입력이 올바르지 않습니다.")
        }
}
