package kr.co.mate.mate_api.application.service.companyprofile.contact

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyContactInformationUpdateResult
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyContactInformationUpdatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyContactInformationPersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 회사 연락처 편집 권한, 전화번호 정규화와 짧은 갱신 transaction을 조정한다. */
@Service
class CompanyContactInformationUpdateService(
    private val authorization: CompanyAuthorizationUseCase,
    private val updatePort: CompanyContactInformationUpdatePort,
    private val clock: Clock,
) : UpdateCompanyContactInformationUseCase {
    /** 권한 확인 뒤 전화번호를 정규화하고 회사 연락처 한 필드만 갱신한다. */
    @Transactional
    override fun update(command: UpdateCompanyContactInformationCommand): CompanyContactInformationUpdateResult {
        // 요청 계정이 대상 회사의 직접 관리 정보를 바꿀 수 있는지 먼저 확인한다.
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_EDIT)

        // 허용된 요청의 전화번호만 공백 제거·비움·길이 규칙으로 정규화한다.
        val telephoneNumber = normalizeTelephoneNumber(command.rawTelephoneNumber)

        // 정규화된 전화번호와 수정 시각만 저장하고 실제 DB 결과를 공개 값으로 돌려준다.
        val stored =
            updatePort.update(
                UpdateCompanyContactInformationPersistenceCommand(
                    companyId = command.companyId,
                    telephoneNumber = telephoneNumber,
                    changedAt = OffsetDateTime.now(clock),
                ),
            ) ?: throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
        return CompanyContactInformationUpdateResult(stored.telephoneNumber, stored.updatedAt)
    }

    /** 앞뒤 공백을 제거하고 빈 값은 null로 바꾸며 저장 한도 30자를 적용한다. */
    private fun normalizeTelephoneNumber(rawValue: String?): String? {
        val normalized = rawValue?.trim()?.takeIf(String::isNotEmpty)
        if (normalized != null && normalized.length > MAX_TELEPHONE_NUMBER_LENGTH) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "전화번호는 30자 이하여야 합니다.")
        }
        return normalized
    }

    private companion object {
        const val MAX_TELEPHONE_NUMBER_LENGTH = 30
    }
}
