package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.UnverifiedCompanyProfilePromotionCoordinator
import kr.co.mate.mate_api.application.port.out.companyregistration.MissingSignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterUnverifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupBusinessStatusCheck
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.UnverifiedCompanyRegistrationPersistencePort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBusinessConnectionCompanyProfilesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.UNVERIFIED_COMPANY_REGISTRATION_REQUESTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 사업자번호 연결을 미인증 회사·최초 ADMIN·수집된 회사정보와 함께 확정한다. */
@Repository
class UnverifiedCompanyRegistrationPersistenceAdapter(
    private val dsl: DSLContext,
    private val membershipWriter: InitialCompanyAdminMembershipWriter,
    private val profilePromotionCoordinator: UnverifiedCompanyProfilePromotionCoordinator,
) : UnverifiedCompanyRegistrationPersistencePort,
    MissingSignupBusinessStatusWritePort {
    /** 등록과 같은 순서로 활성 연결을 먼저 잠가 조회 중 해제·등록된 연결에 결과를 덮어쓰지 않는다. */
    override fun saveIfCurrent(
        target: SignupBusinessStatusCheck,
        status: NtsBusinessStatus,
    ): Boolean =
        dsl.transactionResult { configuration ->
            val tx = DSL.using(configuration)
            tx.lockActiveNumberConnection(target.connectionId, target.accountId, target.businessNumber)
                ?: return@transactionResult false
            val runs = COMPANY_PROFILE_ENRICHMENT_RUNS
            tx
                .update(runs)
                .set(runs.NTS_BUSINESS_STATUS, status.name)
                .where(runs.ID.eq(target.runId))
                .and(runs.ACCOUNT_BUSINESS_CONNECTION_ID.eq(target.connectionId))
                .and(runs.REQUESTED_BY_ACCOUNT_ID.eq(target.accountId))
                .and(runs.BUSINESS_NUMBER.eq(target.businessNumber))
                .and(runs.TRIGGER_TYPE.eq(CompanyProfileEnrichmentTriggerType.SIGNUP.name))
                .and(runs.STATUS.eq(CompanyProfileEnrichmentRunStatus.COMPLETED.name))
                .and(runs.NTS_BUSINESS_STATUS.isNull)
                .execute() == 1
        }

    /** 예상 가능한 충돌은 DB 작업 전체를 되돌린 뒤 호출자가 처리할 수 있는 결과로 바꾼다. */
    override fun register(command: RegisterUnverifiedCompanyPersistenceCommand): UnverifiedCompanyRegistrationPersistenceOutcome =
        try {
            dsl.transactionResult { configuration -> register(DSL.using(configuration), command) }
        } catch (exception: RegistrationOutcomeException) {
            exception.outcome
        } catch (exception: DataAccessException) {
            mapConstraintViolation(exception)
        }

    private fun register(
        tx: DSLContext,
        command: RegisterUnverifiedCompanyPersistenceCommand,
    ): UnverifiedCompanyRegistrationPersistenceOutcome.Registered {
        // 계정 잠금 아래에서 같은 key의 완료 결과를 먼저 확인해, 성공 재요청은 현재 connection 상태와 무관하게 돌려준다.
        val accountStatus =
            tx.lockAccountStatus(command.accountId) ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.AccountNotActive)
        if (accountStatus != AccountStatus.ACTIVE.name) abort(UnverifiedCompanyRegistrationPersistenceOutcome.AccountNotActive)
        tx.findRegistrationRequest(command.accountId, command.idempotencyKey)?.let { request ->
            if (!request.matches(command)) abort(UnverifiedCompanyRegistrationPersistenceOutcome.IdempotencyConflict)
            return tx.replayedResult(request)
        }
        if (tx.hasActiveMembership(command.accountId)) {
            abort(UnverifiedCompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany)
        }

        // 잠글 사업자번호만 읽은 뒤 identity를 먼저 잠가 같은 번호의 번호등록·문서등록 경쟁을 한 줄로 세운다.
        val businessNumber =
            tx.findOwnedConnectionBusinessNumber(command.connectionId, command.accountId)
                ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.NotFound)
        val identity =
            tx.lockBusinessIdentity(businessNumber)
                ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.NotFound)
        if (
            identity.status != BusinessIdentityStatus.UNVERIFIED.name ||
            identity.unverifiedCompanyId != null ||
            identity.verifiedCompanyId != null ||
            tx.hasCompany(businessNumber)
        ) {
            abort(UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists)
        }

        // 사업자번호 다음에 선택 업종을 ID 순으로 잠그고, 요청자의 연결과 수집 작업을 잠가 완료 여부를 다시 확인한다.
        val selected =
            command.industries?.let {
                tx.lockRegistrationIndustries(it, command.manualCapabilityIndustryId)
                    ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive)
            }
        tx.lockActiveNumberConnection(command.connectionId, command.accountId, businessNumber)
            ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.NotFound)
        val lockedRun =
            profilePromotionCoordinator.lockReadyRun(tx, command.connectionId, command.accountId)
                ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.SignupProfileNotReady)
        if (lockedRun.businessClosed) abort(UnverifiedCompanyRegistrationPersistenceOutcome.BusinessClosed)
        val profile =
            tx.lockRegisteredCompanyProfile(command.connectionId)
                ?: abort(UnverifiedCompanyRegistrationPersistenceOutcome.SignupProfileNotReady)
        if (profile.observedAt?.isEqual(command.expectedProfileObservedAt) != true) {
            abort(UnverifiedCompanyRegistrationPersistenceOutcome.StateConflict)
        }
        val companyName = profile.companyName?.trim().orEmpty()
        if (companyName.isEmpty()) abort(UnverifiedCompanyRegistrationPersistenceOutcome.SignupProfileNotReady)

        val registeredAt = tx.databaseNow()
        val companyId = tx.insertCompany(command, businessNumber, profile, companyName, registeredAt)
        val membership = membershipWriter.insert(tx, command.accountId, companyId, command.positionSelection, registeredAt)

        // 수집 종류별 저장기가 성공한 결과만 옮기므로, 실패·데이터 없음으로 끝난 단계는 등록을 막지 않는다.
        profilePromotionCoordinator.promote(tx, lockedRun, companyId, businessNumber, registeredAt, selected)
        tx.linkIdentityToUnverifiedCompany(businessNumber, companyId, registeredAt)
        tx.finishConnection(command.connectionId, command.accountId, businessNumber, registeredAt)
        tx.insertRegistrationRequest(command, businessNumber, companyId, membership.membershipId, registeredAt)

        return UnverifiedCompanyRegistrationPersistenceOutcome.Registered(
            companyId = companyId,
            membershipId = membership.membershipId,
            positionId = membership.position.id,
            positionName = membership.position.name,
            representative = membership.position.representative,
            replayed = false,
        )
    }

    private fun DSLContext.lockAccountStatus(accountId: Long): String? =
        select(ACCOUNTS.STATUS)
            .from(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne(ACCOUNTS.STATUS)

    private fun DSLContext.findRegistrationRequest(
        accountId: Long,
        idempotencyKey: UUID,
    ): Record? =
        selectFrom(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS)
            .where(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.ACCOUNT_ID.eq(accountId))
            .and(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .fetchOne()

    private fun Record.matches(command: RegisterUnverifiedCompanyPersistenceCommand): Boolean =
        this[UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.REQUEST_DIGEST]?.trim() == command.requestDigest.value &&
            this[UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.CONNECTION_ID] == command.connectionId

    private fun DSLContext.replayedResult(request: Record): UnverifiedCompanyRegistrationPersistenceOutcome.Registered {
        val companyId = required(request[UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.COMPANY_ID], "등록 결과 회사 ID가 없습니다.")
        val membershipId =
            required(request[UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.MEMBERSHIP_ID], "등록 결과 소속 ID가 없습니다.")
        val position =
            select(COMPANY_POSITIONS.ID, COMPANY_POSITIONS.NAME, COMPANY_POSITIONS.TYPE)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
                .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .fetchOne()
                ?: persistenceError("등록 replay의 직급을 찾을 수 없습니다.")
        return UnverifiedCompanyRegistrationPersistenceOutcome.Registered(
            companyId = companyId,
            membershipId = membershipId,
            positionId = required(position[COMPANY_POSITIONS.ID], "등록 직급 ID가 없습니다."),
            positionName = required(position[COMPANY_POSITIONS.NAME], "등록 직급 이름이 없습니다."),
            representative = position[COMPANY_POSITIONS.TYPE] == "REPRESENTATIVE",
            replayed = true,
        )
    }

    private fun DSLContext.hasActiveMembership(accountId: Long): Boolean =
        fetchExists(
            selectOne()
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name)),
        )

    private fun DSLContext.findOwnedConnectionBusinessNumber(
        connectionId: UUID,
        accountId: Long,
    ): String? =
        select(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
            .from(ACCOUNT_BUSINESS_CONNECTIONS)
            .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
            .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
            .fetchOne(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
            ?.trim()

    private fun DSLContext.lockBusinessIdentity(businessNumber: String) =
        selectFrom(BUSINESS_IDENTITIES)
            .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber))
            .forUpdate()
            .fetchOne()

    private fun DSLContext.hasCompany(businessNumber: String): Boolean =
        fetchExists(selectOne().from(COMPANIES).where(COMPANIES.BUSINESS_NUMBER.eq(businessNumber)))

    private fun DSLContext.lockActiveNumberConnection(
        connectionId: UUID,
        accountId: Long,
        businessNumber: String,
    ) = selectFrom(ACCOUNT_BUSINESS_CONNECTIONS)
        .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
        .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
        .and(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER.eq(businessNumber))
        .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
        .and(ACCOUNT_BUSINESS_CONNECTIONS.SOURCE.eq(AccountBusinessConnectionSource.NUMBER_ONLY.name))
        .forUpdate()
        .fetchOne()

    private fun DSLContext.lockRegisteredCompanyProfile(connectionId: UUID): AccountBusinessConnectionCompanyProfilesRecord? =
        selectFrom(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES)
            .where(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID.eq(connectionId))
            .and(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.LOOKUP_STATUS.eq(REGISTERED_LOOKUP_STATUS))
            .forUpdate()
            .fetchOne()

    private fun DSLContext.insertCompany(
        command: RegisterUnverifiedCompanyPersistenceCommand,
        businessNumber: String,
        profile: AccountBusinessConnectionCompanyProfilesRecord,
        companyName: String,
        registeredAt: OffsetDateTime,
    ): Long =
        insertInto(COMPANIES)
            .set(COMPANIES.TYPE, CompanyType.CLIENT.name)
            .set(COMPANIES.COMPANY_NAME, companyName)
            .set(COMPANIES.BUSINESS_NUMBER, businessNumber)
            .set(COMPANIES.REPRESENTATIVE_NAME, profile.representativeName?.trim())
            .set(COMPANIES.BASE_ADDRESS, profile.baseAddress?.trim())
            .set(COMPANIES.DETAIL_ADDRESS, profile.detailAddress?.trim())
            .set(COMPANIES.REGION_ID, command.regionId)
            .set(COMPANIES.PHONE, profile.telephoneNumber?.trim())
            .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, command.preferredBidNoticeAmountRange?.name)
            .set(COMPANIES.VERIFICATION_STATUS, UNVERIFIED_COMPANY_STATUS)
            .set(COMPANIES.CREATED_AT, registeredAt)
            .set(COMPANIES.UPDATED_AT, registeredAt)
            .returning(COMPANIES.ID)
            .fetchOne(COMPANIES.ID)
            ?: persistenceError("미인증 회사를 생성할 수 없습니다.")

    private fun DSLContext.linkIdentityToUnverifiedCompany(
        businessNumber: String,
        companyId: Long,
        registeredAt: OffsetDateTime,
    ) {
        val updated =
            update(BUSINESS_IDENTITIES)
                .set(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID, companyId)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, registeredAt)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber))
                .and(BUSINESS_IDENTITIES.STATUS.eq(BusinessIdentityStatus.UNVERIFIED.name))
                .and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.isNull)
                .and(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID.isNull)
                .execute()
        if (updated != 1) abort(UnverifiedCompanyRegistrationPersistenceOutcome.StateConflict)
    }

    /** 파생 filter와 실행 중인 구형 job만 정리하고 다른 사용자의 같은 번호 connection은 그대로 둔다. */
    private fun DSLContext.finishConnection(
        connectionId: UUID,
        accountId: Long,
        businessNumber: String,
        registeredAt: OffsetDateTime,
    ) {
        deleteFrom(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS)
            .where(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.CONNECTION_ID.eq(connectionId))
            .execute()
        val activeJobIds =
            selectFrom(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID.eq(connectionId))
                .forUpdate()
                .fetch()
                .filter { it.status in ACTIVE_LEGACY_JOB_STATUSES }
                .mapNotNull { it.id }
        if (activeJobIds.isNotEmpty()) {
            val cancelled =
                update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.CANCELLED.name)
                    .setNull(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT)
                    .setNull(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER)
                    .setNull(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL)
                    .setNull(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, registeredAt)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, registeredAt)
                    .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID.`in`(activeJobIds))
                    .and(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS.`in`(ACTIVE_LEGACY_JOB_STATUSES))
                    .execute()
            if (cancelled != activeJobIds.size) abort(UnverifiedCompanyRegistrationPersistenceOutcome.StateConflict)
        }
        val claimed =
            update(ACCOUNT_BUSINESS_CONNECTIONS)
                .set(ACCOUNT_BUSINESS_CONNECTIONS.STATUS, AccountBusinessConnectionStatus.CLAIMED.name)
                .set(ACCOUNT_BUSINESS_CONNECTIONS.CLAIMED_AT, registeredAt)
                .set(ACCOUNT_BUSINESS_CONNECTIONS.UPDATED_AT, registeredAt)
                .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
                .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
                .and(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER.eq(businessNumber))
                .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                .execute()
        if (claimed != 1) abort(UnverifiedCompanyRegistrationPersistenceOutcome.StateConflict)
    }

    private fun DSLContext.insertRegistrationRequest(
        command: RegisterUnverifiedCompanyPersistenceCommand,
        businessNumber: String,
        companyId: Long,
        membershipId: Long,
        registeredAt: OffsetDateTime,
    ) {
        val inserted =
            insertInto(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.ACCOUNT_ID, command.accountId)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.REQUEST_DIGEST, command.requestDigest.value)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.CONNECTION_ID, command.connectionId)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.BUSINESS_NUMBER, businessNumber)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.COMPANY_ID, companyId)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.MEMBERSHIP_ID, membershipId)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.CREATED_AT, registeredAt)
                .set(UNVERIFIED_COMPANY_REGISTRATION_REQUESTS.COMPLETED_AT, registeredAt)
                .execute()
        if (inserted != 1) persistenceError("미인증 회사 등록 결과를 저장할 수 없습니다.")
    }

    private fun DSLContext.databaseNow(): OffsetDateTime =
        required(
            select(DSL.currentOffsetDateTime()).fetchOne(0, OffsetDateTime::class.java),
            "DB 현재시각을 조회할 수 없습니다.",
        )

    private fun mapConstraintViolation(exception: DataAccessException): UnverifiedCompanyRegistrationPersistenceOutcome =
        when (exception.postgresConstraintName()) {
            COMPANY_UNVERIFIED_BUSINESS_NUMBER_UNIQUE,
            IDENTITY_UNVERIFIED_COMPANY_UNIQUE,
            -> UnverifiedCompanyRegistrationPersistenceOutcome.CompanyAlreadyExists
            ACTIVE_MEMBERSHIP_UNIQUE -> UnverifiedCompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany
            REGISTRATION_REQUEST_PRIMARY_KEY,
            REGISTRATION_REQUEST_CONNECTION_UNIQUE,
            -> UnverifiedCompanyRegistrationPersistenceOutcome.IdempotencyConflict
            null -> persistenceError("미인증 회사 등록 DB 작업을 완료할 수 없습니다.")
            else -> persistenceError("미인증 회사 등록 DB 제약을 만족할 수 없습니다.")
        }

    private fun Throwable.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) return current.serverErrorMessage?.constraint
            current = current.cause
        }
        return null
    }

    private fun abort(outcome: UnverifiedCompanyRegistrationPersistenceOutcome): Nothing = throw RegistrationOutcomeException(outcome)

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private class RegistrationOutcomeException(
        val outcome: UnverifiedCompanyRegistrationPersistenceOutcome,
    ) : RuntimeException(null, null, false, false)

    private companion object {
        const val REGISTERED_LOOKUP_STATUS = "REGISTERED"
        const val UNVERIFIED_COMPANY_STATUS = "UNVERIFIED"
        const val COMPANY_UNVERIFIED_BUSINESS_NUMBER_UNIQUE = "uq_companies_active_unverified_business_number"
        const val IDENTITY_UNVERIFIED_COMPANY_UNIQUE = "business_identities_unverified_company_id_key"
        const val ACTIVE_MEMBERSHIP_UNIQUE = "uq_company_memberships_active_account"
        const val REGISTRATION_REQUEST_PRIMARY_KEY = "pk_unverified_company_registration_requests"
        const val REGISTRATION_REQUEST_CONNECTION_UNIQUE = "uq_unverified_company_registration_requests_connection"
        private val ACTIVE_LEGACY_JOB_STATUSES =
            setOf(
                AccountBusinessConnectionEnrichmentStatus.PENDING.name,
                AccountBusinessConnectionEnrichmentStatus.PROCESSING.name,
                AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT.name,
            )
    }
}
