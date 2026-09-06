package kr.co.mate.mate_api.domain.companyregistration

/** 미인증 회사 충돌의 등록 선택이다. 외부인의 REUSE_EXISTING은 동일 ID 인수가 아닌 합치기 제안이다. */
enum class CompanyRegistrationConflictChoice {
    REUSE_EXISTING,
    CREATE_NEW_VERIFIED,
}

/** 등록 제안에서 선택에 필요한 기존 회사의 최소 정보와 허용 선택을 표현한다. */
class CompanyRegistrationConflict(
    val existingCompanyId: Long,
    val existingCompanyName: String,
    val allowedChoices: Set<CompanyRegistrationConflictChoice>,
    val reuseMode: CompanyRegistrationReuseMode? = null,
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
    /**
     * 현재 소속과 문서관리 권한으로 등록 선택과 REUSE의 의미를 판정한다.
     * @param existingCompanyId 같은 사업자번호의 미인증 회사 ID
     * @param existingCompanyName 선택 화면에 표시할 기존 회사명
     * @param activeMembershipCompanyId 현재 활성 소속 회사 ID이며 null이면 외부 인증자다.
     * @param canManageVerification 현재 소속에서 인증 문서를 관리할 권한이 있는지 여부
     * @return 허용 선택과 자기 회사 인증 또는 별도 회사의 합치기 제안 의미. 선택이 불가능하면 choices가 비어 있다.
     */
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
        return CompanyRegistrationConflict(
            existingCompanyId,
            existingCompanyName,
            choices,
            when {
                CompanyRegistrationConflictChoice.REUSE_EXISTING !in choices -> null
                activeMembershipCompanyId == existingCompanyId -> CompanyRegistrationReuseMode.VERIFY_CURRENT_COMPANY
                else -> CompanyRegistrationReuseMode.PROPOSE_MERGE
            },
        )
    }
}

/** 등록 transaction이 DB를 잠그기 전에 선택할 충돌 처리 경로다. */
sealed interface CompanyRegistrationConflictResolution {
    data class CreateVerified(
        val sourceCompanyId: Long?,
        val proposeMerge: Boolean = false,
    ) : CompanyRegistrationConflictResolution

    data class ReuseAsMember(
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
    /**
     * 외부인은 항상 별도 인증 회사로 보내며, 본인 회사의 적격 인증만 동일 ID를 재사용한다.
     * @param unverifiedCompanyId 같은 사업자번호의 미인증 회사 ID이며 없으면 일반 생성 경로다.
     * @param activeMembershipCompanyId 현재 활성 소속 회사 ID이며 null이면 외부 인증자다.
     * @param choice 사용자의 충돌 처리 선택이며 충돌 회사가 없을 때만 생략할 수 있다.
     * @return 새 회사 생성·최초 제안 여부, 자기 회사 인증 또는 허용되지 않는 선택의 실패 사유
     */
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
                CompanyRegistrationConflictResolution.CreateVerified(unverifiedCompanyId, proposeMerge = true)
            CompanyRegistrationConflictChoice.CREATE_NEW_VERIFIED ->
                CompanyRegistrationConflictResolution.CreateVerified(unverifiedCompanyId)
        }
    }

    private fun failure(reason: CompanyRegistrationConflictResolutionFailure) = CompanyRegistrationConflictResolution.Failure(reason)
}

/** REUSE_EXISTING 선택이 자기 회사 인증인지 별도 인증 회사에서 보내는 합치기 제안인지 명시한다. */
enum class CompanyRegistrationReuseMode {
    VERIFY_CURRENT_COMPANY,
    PROPOSE_MERGE,
}
