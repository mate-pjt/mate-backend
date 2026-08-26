package kr.co.mate.mate_api.domain.companyregistration

/** 미인증 회사 충돌이 있을 때 사용자가 선택할 수 있는 등록 방식이다. */
enum class CompanyRegistrationConflictChoice {
    REUSE_EXISTING,
    CREATE_NEW_VERIFIED,
}

/** 등록 제안에서 선택에 필요한 기존 회사의 최소 정보와 허용 선택을 표현한다. */
class CompanyRegistrationConflict(
    val existingCompanyId: Long,
    val existingCompanyName: String,
    val allowedChoices: Set<CompanyRegistrationConflictChoice>,
) {
    init {
        require(existingCompanyId > 0L) { "Existing company ID must be positive" }
        require(existingCompanyName.isNotBlank()) { "Existing company name must not be blank" }
    }

    override fun toString(): String =
        "CompanyRegistrationConflict(existingCompanyId=$existingCompanyId, choices=$allowedChoices, values=[REDACTED])"
}

/** 기존 회사와 요청자의 소속·문서관리 권한 사실을 등록 선택으로 변환한다. */
class CompanyRegistrationConflictChoicePolicy {
    /** 다른 활성 소속은 선택을 막고, 기존 회사의 인증 가능 구성원은 이어쓰기만 허용한다. */
    fun resolve(
        existingCompanyId: Long,
        existingCompanyName: String,
        activeMembershipCompanyId: Long?,
        canManageVerification: Boolean,
    ): CompanyRegistrationConflict {
        val choices =
            when {
                activeMembershipCompanyId == null -> CompanyRegistrationConflictChoice.entries.toSet()
                activeMembershipCompanyId == existingCompanyId && canManageVerification ->
                    setOf(CompanyRegistrationConflictChoice.REUSE_EXISTING)
                else -> emptySet()
            }
        return CompanyRegistrationConflict(existingCompanyId, existingCompanyName, choices)
    }
}

/** 등록 transaction이 DB를 잠그기 전에 선택할 충돌 처리 경로다. */
sealed interface CompanyRegistrationConflictResolution {
    data class CreateVerified(
        val sourceCompanyId: Long?,
    ) : CompanyRegistrationConflictResolution

    data class ReuseAsMember(
        val companyId: Long,
    ) : CompanyRegistrationConflictResolution

    data class ReuseAsExternal(
        val companyId: Long,
    ) : CompanyRegistrationConflictResolution

    data class Failure(
        val reason: CompanyRegistrationConflictResolutionFailure,
    ) : CompanyRegistrationConflictResolution
}

/** 충돌 선택을 확정할 수 없는 도메인 이유다. */
enum class CompanyRegistrationConflictResolutionFailure {
    CHOICE_REQUIRED,
    CHOICE_NOT_ALLOWED,
    ACCOUNT_ALREADY_HAS_COMPANY,
}

/** 잠금과 저장을 알지 않고 identity·소속·사용자 선택 사실만 처리 경로로 바꾼다. */
class CompanyRegistrationConflictResolutionPolicy {
    /** 기존 회사가 없으면 일반 등록으로, 있으면 요청자의 현재 소속을 보존하는 한 경로로 결정한다. */
    fun resolve(
        unverifiedCompanyId: Long?,
        activeMembershipCompanyId: Long?,
        choice: CompanyRegistrationConflictChoice?,
    ): CompanyRegistrationConflictResolution {
        if (unverifiedCompanyId == null) {
            return when {
                choice != null -> failure(CompanyRegistrationConflictResolutionFailure.CHOICE_NOT_ALLOWED)
                activeMembershipCompanyId != null ->
                    failure(CompanyRegistrationConflictResolutionFailure.ACCOUNT_ALREADY_HAS_COMPANY)
                else -> CompanyRegistrationConflictResolution.CreateVerified(null)
            }
        }
        if (activeMembershipCompanyId != null && activeMembershipCompanyId != unverifiedCompanyId) {
            return failure(CompanyRegistrationConflictResolutionFailure.ACCOUNT_ALREADY_HAS_COMPANY)
        }
        if (choice == null) {
            return failure(CompanyRegistrationConflictResolutionFailure.CHOICE_REQUIRED)
        }
        if (activeMembershipCompanyId == unverifiedCompanyId) {
            return if (choice == CompanyRegistrationConflictChoice.REUSE_EXISTING) {
                CompanyRegistrationConflictResolution.ReuseAsMember(unverifiedCompanyId)
            } else {
                failure(CompanyRegistrationConflictResolutionFailure.CHOICE_NOT_ALLOWED)
            }
        }
        return when (choice) {
            CompanyRegistrationConflictChoice.REUSE_EXISTING ->
                CompanyRegistrationConflictResolution.ReuseAsExternal(unverifiedCompanyId)
            CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED ->
                CompanyRegistrationConflictResolution.CreateVerified(unverifiedCompanyId)
        }
    }

    private fun failure(reason: CompanyRegistrationConflictResolutionFailure) = CompanyRegistrationConflictResolution.Failure(reason)
}
