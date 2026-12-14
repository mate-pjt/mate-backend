package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileLookupStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnection
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyregistration.CompanyOnboardingRequestDigest
import java.time.OffsetDateTime
import java.util.UUID

/** 번호-only connection을 Account membership과 경쟁 없이 저장하는 persistence 경계다. */
interface AccountBusinessConnectionPersistencePort {
    /**
     * Account row를 먼저 잠근 뒤 ACTIVE membership을 확인하고 business identity를 잠근다.
     * 같은 transaction에서 connection, 멱등 요청 이력과 SIGNUP run·세 step을 함께 만든다.
     */
    fun create(command: CreateAccountBusinessConnectionPersistenceCommand): AccountBusinessConnectionCreationOutcome

    /** 인증된 Account 자신의 ACTIVE connection만 조회한다. */
    fun findCurrent(accountId: Long): AccountBusinessConnectionCurrentRecord?

    /**
     * 계정과 활성 연결을 잠그고, 연결 ID가 주어지면 대조한 뒤 필터 삭제와 보강 취소, 연결 해제를 함께 처리한다.
     *
     * @param command 해제 대상 계정, 해제 시각과 대조할 연결 ID
     * @return 해제 결과. 비활성 계정, 미연결, 연결 ID 불일치는 변경 없이 구분해 반환한다.
     */
    fun clearCurrent(command: ClearAccountBusinessConnectionPersistenceCommand): AccountBusinessConnectionClearOutcome
}

/** 번호-only connection과 최초 enrichment job을 원자적으로 만들기 위한 입력이다. */
data class CreateAccountBusinessConnectionPersistenceCommand(
    val connectionId: UUID,
    val enrichmentRunId: UUID,
    val enrichmentStepIds: Map<CompanyProfileEnrichmentStepType, UUID>,
    val accountId: Long,
    val businessNumber: BusinessNumber,
    val idempotencyKey: UUID,
    val requestDigest: CompanyOnboardingRequestDigest,
    val connectedAt: OffsetDateTime,
) {
    init {
        require(accountId > 0L) { "Business connection account ID must be positive" }
        require(enrichmentStepIds.keys == CompanyProfileEnrichmentPolicy.STEP_ORDER.toSet()) {
            "Business connection enrichment step IDs must contain the exact step set"
        }
    }

    override fun toString(): String =
        "CreateAccountBusinessConnectionPersistenceCommand(" +
            "connectionId=$connectionId, enrichmentRunId=$enrichmentRunId, " +
            "accountId=$accountId, idempotencyKey=$idempotencyKey, request=[REDACTED])"
}

/** connection 생성의 멱등 replay와 충돌을 회사 정보 노출 없이 구분한다. */
sealed interface AccountBusinessConnectionCreationOutcome {
    data class Accepted(
        val current: AccountBusinessConnectionCurrentRecord,
        val replayed: Boolean,
    ) : AccountBusinessConnectionCreationOutcome

    data object AccountNotActive : AccountBusinessConnectionCreationOutcome

    data object AccountAlreadyHasCompany : AccountBusinessConnectionCreationOutcome

    data object BusinessAlreadyVerified : AccountBusinessConnectionCreationOutcome

    data object ActiveConnectionConflict : AccountBusinessConnectionCreationOutcome

    data object IdempotencyConflict : AccountBusinessConnectionCreationOutcome
}

/** 현재 번호-only connection을 사용자 요청으로 종료하는 입력이다. */
data class ClearAccountBusinessConnectionPersistenceCommand(
    val accountId: Long,
    val clearedAt: OffsetDateTime,
    /** null이면 잠근 시점의 활성 연결을 ID 대조 없이 해제한다. */
    val expectedConnectionId: UUID? = null,
) {
    init {
        require(accountId > 0L) { "Business connection account ID must be positive" }
    }
}

/** connection 종료를 같은 결과로 replay할 수 있게 구분한다. */
sealed interface AccountBusinessConnectionClearOutcome {
    data class Cleared(
        val connection: AccountBusinessConnection,
    ) : AccountBusinessConnectionClearOutcome

    data object NotConnected : AccountBusinessConnectionClearOutcome

    data object ActiveConnectionConflict : AccountBusinessConnectionClearOutcome

    data object AccountNotActive : AccountBusinessConnectionClearOutcome
}

/** 번호-only 연결과 비동기 보강 상태를 한 번에 조회하는 사용자 전용 read model이다. */
data class AccountBusinessConnectionCurrentRecord(
    val connection: AccountBusinessConnection,
    val identityStatus: BusinessIdentityStatus,
    val enrichmentStatus: AccountBusinessConnectionEnrichmentStatus,
    val companyProfile: AccountBusinessConnectionCompanyProfileRecord?,
    val primaryIndustry: AccountBusinessConnectionPrimaryIndustryRecord?,
    val reportSnapshotId: UUID?,
    val enrichmentRun: CompanyProfileEnrichmentRunResult,
    val businessStatus: NtsBusinessStatus? = null,
) {
    init {
        require(connection.status == AccountBusinessConnectionStatus.ACTIVE) { "Current connection must be active" }
        require(connection.source == AccountBusinessConnectionSource.NUMBER_ONLY) { "Current connection must be number-only" }
        require(identityStatus == BusinessIdentityStatus.UNVERIFIED) { "Current connection identity must be unverified" }
    }

    override fun toString(): String =
        "AccountBusinessConnectionCurrentRecord(connectionId=${connection.id}, " +
            "identityStatus=$identityStatus, enrichmentStatus=$enrichmentStatus, runId=${enrichmentRun.id}, values=[REDACTED])"
}

/** 나라장터 기본정보 step이 실제로 확인한 nullable 회사 profile이다. */
class AccountBusinessConnectionCompanyProfileRecord(
    val lookupStatus: SignupCompanyBasicProfileLookupStatus,
    val companyName: String?,
    val representativeName: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val observedAt: OffsetDateTime,
) {
    override fun toString(): String =
        "AccountBusinessConnectionCompanyProfileRecord(lookupStatus=$lookupStatus, observedAt=$observedAt, values=[REDACTED])"
}

/** 파생 filter에서 사용자에게 보여줄 active 업종 마스터 최소 정보다. */
data class AccountBusinessConnectionPrimaryIndustryRecord(
    val industryId: Long,
    val code: String,
    val name: String,
    val enrichedAt: OffsetDateTime,
) {
    init {
        require(industryId > 0L) { "Primary industry ID must be positive" }
        require(code.isNotBlank()) { "Primary industry code must not be blank" }
        require(name.isNotBlank()) { "Primary industry name must not be blank" }
    }
}
