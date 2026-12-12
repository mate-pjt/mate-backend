package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationIndustries
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import java.time.OffsetDateTime
import java.util.UUID

/** 번호 연결을 미인증 회사와 최초 ADMIN으로 확정하는 단일 DB transaction 경계다. */
fun interface UnverifiedCompanyRegistrationPersistencePort {
    /**
     * 구현은 account → business identity → connection → SIGNUP run/steps 순서로 잠근다.
     * 잠금 안에서 기본정보 REGISTERED와 회사명을 재확인하고 외부 API는 호출하지 않는다.
     */
    fun register(command: RegisterUnverifiedCompanyPersistenceCommand): UnverifiedCompanyRegistrationPersistenceOutcome
}

data class RegisterUnverifiedCompanyPersistenceCommand(
    val accountId: Long,
    val idempotencyKey: UUID,
    val requestDigest: CompanyOnboardingRequestDigest,
    val connectionId: UUID,
    /** 지역 계산에 사용한 회사 기본정보가 transaction 안에서도 같은 버전인지 확인하는 시각이다. */
    val expectedProfileObservedAt: OffsetDateTime,
    /** 회사 기본정보 주소가 현재 지역 마스터에서 하나로 확정된 경우의 지역 ID다. */
    val regionId: Long?,
    val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    val positionSelection: CompanyRegistrationPositionSelection,
    val industries: CompanyRegistrationIndustries? = null,
    val manualCapabilityIndustryId: Long? = null,
) {
    init {
        require(regionId == null || regionId > 0L) { "Unverified company registration region ID must be positive" }
    }
}

sealed interface UnverifiedCompanyRegistrationPersistenceOutcome {
    data class Registered(
        val companyId: Long,
        val membershipId: Long,
        val positionId: Long,
        val positionName: String,
        val representative: Boolean,
        val replayed: Boolean,
    ) : UnverifiedCompanyRegistrationPersistenceOutcome

    data object NotFound : UnverifiedCompanyRegistrationPersistenceOutcome

    data object AccountNotActive : UnverifiedCompanyRegistrationPersistenceOutcome

    data object AccountAlreadyHasCompany : UnverifiedCompanyRegistrationPersistenceOutcome

    data object CompanyAlreadyExists : UnverifiedCompanyRegistrationPersistenceOutcome

    data object BusinessClosed : UnverifiedCompanyRegistrationPersistenceOutcome

    data object PrimaryIndustryNotActive : UnverifiedCompanyRegistrationPersistenceOutcome

    data object SignupProfileNotReady : UnverifiedCompanyRegistrationPersistenceOutcome

    data object IdempotencyConflict : UnverifiedCompanyRegistrationPersistenceOutcome

    data object StateConflict : UnverifiedCompanyRegistrationPersistenceOutcome
}
