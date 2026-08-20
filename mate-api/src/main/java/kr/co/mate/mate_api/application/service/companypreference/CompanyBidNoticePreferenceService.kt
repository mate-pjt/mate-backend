package kr.co.mate.mate_api.application.service.companypreference

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companypreference.CompanyBidNoticePreferenceResult
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.GetCompanyBidNoticePreferenceUseCase
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceUseCase
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferencePersistencePort
import kr.co.mate.mate_api.application.port.out.companypreference.CompanyBidNoticePreferenceReadModel
import kr.co.mate.mate_api.application.port.out.companypreference.UpdateCompanyBidNoticePreferencePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 회사 ADMIN 권한과 path 회사 일치를 확인한 뒤 희망 공고 금액대 조회·수정을 조정한다. */
@Service
class CompanyBidNoticePreferenceService(
    private val membershipQuery: CompanyMembershipQueryUseCase,
    private val persistencePort: CompanyBidNoticePreferencePersistencePort,
    private val clock: Clock,
) : GetCompanyBidNoticePreferenceUseCase,
    UpdateCompanyBidNoticePreferenceUseCase {
    /** active ADMIN의 회사 선호를 읽고 soft-delete·미존재 회사를 같은 404로 처리한다. */
    @Transactional(readOnly = true)
    override fun get(command: GetCompanyBidNoticePreferenceCommand): CompanyBidNoticePreferenceResult {
        requireValidCompanyId(command.companyId)
        requireCompanyAdmin(command.accountId, command.companyId)
        return persistencePort.findActive(command.companyId)?.toResult() ?: companyNotFound()
    }

    /** active ADMIN의 회사 선호를 단일 atomic update로 확정한다. */
    @Transactional
    override fun update(command: UpdateCompanyBidNoticePreferenceCommand): CompanyBidNoticePreferenceResult {
        requireValidCompanyId(command.companyId)
        requireCompanyAdmin(command.accountId, command.companyId)
        return persistencePort
            .updateActive(
                UpdateCompanyBidNoticePreferencePersistenceCommand(
                    command.companyId,
                    command.preferredBidNoticeAmountRange,
                    OffsetDateTime.now(clock),
                ),
            )?.toResult() ?: companyNotFound()
    }

    /** 존재 여부를 조회하기 전에 소속 회사와 path 회사를 대조해 타회사 노출을 막는다. */
    private fun requireCompanyAdmin(
        accountId: Long,
        companyId: Long,
    ) {
        val membership = membershipQuery.requireRole(accountId, CompanyRole.ADMIN)
        if (membership.companyId != companyId) {
            throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        }
    }

    /** persistence와 권한 조회 전에 잘못된 path ID를 공통 입력 오류로 정규화한다. */
    private fun requireValidCompanyId(companyId: Long) {
        if (companyId <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
    }

    private fun CompanyBidNoticePreferenceReadModel.toResult(): CompanyBidNoticePreferenceResult =
        CompanyBidNoticePreferenceResult(preferredBidNoticeAmountRange)

    private fun companyNotFound(): Nothing = throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
}
