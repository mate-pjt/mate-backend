package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.SignupProfileRunTransactionSupport
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionClearOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCreationOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCurrentRecord
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CreateAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnection
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionClearReason
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionSource
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBusinessConnectionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 번호-only connection과 요청 이력, 최초 보강 job을 하나의 PostgreSQL transaction으로 저장한다. */
@Repository
class AccountBusinessConnectionPersistenceAdapter(
    private val dsl: DSLContext,
    private val signupRunSupport: SignupProfileRunTransactionSupport,
    private val profileQuery: AccountBusinessConnectionProfileQuery,
) : AccountBusinessConnectionPersistencePort {
    override fun create(command: CreateAccountBusinessConnectionPersistenceCommand): AccountBusinessConnectionCreationOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val accountStatus =
                    tx.lockAccountStatus(command.accountId)
                        ?: return@transactionResult AccountBusinessConnectionCreationOutcome.AccountNotActive
                if (accountStatus != AccountStatus.ACTIVE.name) {
                    return@transactionResult AccountBusinessConnectionCreationOutcome.AccountNotActive
                }

                tx.findRequest(command.accountId, command.idempotencyKey)?.let { request ->
                    if (
                        request[ACCOUNT_BUSINESS_CONNECTION_REQUESTS.BUSINESS_NUMBER]?.trim() != command.businessNumber.value ||
                        request[ACCOUNT_BUSINESS_CONNECTION_REQUESTS.REQUEST_DIGEST] != command.requestDigest.value
                    ) {
                        return@transactionResult AccountBusinessConnectionCreationOutcome.IdempotencyConflict
                    }
                    val connectionId =
                        required(
                            request[ACCOUNT_BUSINESS_CONNECTION_REQUESTS.CONNECTION_ID],
                            "연결 요청의 connection ID가 없습니다.",
                        )
                    val current =
                        profileQuery.findCurrent(tx, command.accountId, connectionId)
                            ?: return@transactionResult AccountBusinessConnectionCreationOutcome.ActiveConnectionConflict
                    return@transactionResult AccountBusinessConnectionCreationOutcome.Accepted(current, replayed = true)
                }

                if (tx.hasActiveMembership(command.accountId)) {
                    return@transactionResult AccountBusinessConnectionCreationOutcome.AccountAlreadyHasCompany
                }
                val preflightActiveConnection = tx.findActiveConnection(command.accountId)
                if (
                    preflightActiveConnection != null &&
                    preflightActiveConnection.businessNumber?.trim() != command.businessNumber.value
                ) {
                    return@transactionResult AccountBusinessConnectionCreationOutcome.ActiveConnectionConflict
                }
                if (tx.hasCompany(command.businessNumber.value)) {
                    return@transactionResult AccountBusinessConnectionCreationOutcome.BusinessAlreadyVerified
                }

                tx
                    .insertInto(BUSINESS_IDENTITIES)
                    .set(BUSINESS_IDENTITIES.BUSINESS_NUMBER, command.businessNumber.value)
                    .set(BUSINESS_IDENTITIES.STATUS, BusinessIdentityStatus.UNVERIFIED.name)
                    .set(BUSINESS_IDENTITIES.CREATED_AT, command.connectedAt)
                    .set(BUSINESS_IDENTITIES.UPDATED_AT, command.connectedAt)
                    .onConflict(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
                    .doNothing()
                    .execute()
                val identityStatus =
                    tx
                        .select(BUSINESS_IDENTITIES.STATUS)
                        .from(BUSINESS_IDENTITIES)
                        .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(command.businessNumber.value))
                        .forUpdate()
                        .fetchOne(BUSINESS_IDENTITIES.STATUS)
                        ?: persistenceError("사업자 identity를 잠글 수 없습니다.")
                if (identityStatus != BusinessIdentityStatus.UNVERIFIED.name) {
                    return@transactionResult AccountBusinessConnectionCreationOutcome.BusinessAlreadyVerified
                }

                val activeConnection = tx.findActiveConnection(command.accountId)
                if (activeConnection != null) {
                    if (activeConnection.businessNumber?.trim() != command.businessNumber.value) {
                        return@transactionResult AccountBusinessConnectionCreationOutcome.ActiveConnectionConflict
                    }
                    val connectionId = required(activeConnection.id, "활성 connection ID가 없습니다.")
                    tx.insertRequest(command, connectionId)
                    val current =
                        profileQuery.findCurrent(tx, command.accountId, connectionId)
                            ?: persistenceError("재사용할 활성 connection을 조회할 수 없습니다.")
                    return@transactionResult AccountBusinessConnectionCreationOutcome.Accepted(current, replayed = true)
                }

                tx
                    .insertInto(ACCOUNT_BUSINESS_CONNECTIONS)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.ID, command.connectionId)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID, command.accountId)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER, command.businessNumber.value)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.STATUS, AccountBusinessConnectionStatus.ACTIVE.name)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.SOURCE, AccountBusinessConnectionSource.NUMBER_ONLY.name)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CONNECTED_AT, command.connectedAt)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CREATED_AT, command.connectedAt)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.UPDATED_AT, command.connectedAt)
                    .execute()
                tx.insertRequest(command, command.connectionId)
                signupRunSupport.insert(
                    tx = tx,
                    connectionId = command.connectionId,
                    accountId = command.accountId,
                    businessNumber = command.businessNumber,
                    runId = command.enrichmentRunId,
                    stepIds = command.enrichmentStepIds,
                    now = command.connectedAt,
                )
                val current =
                    profileQuery.findCurrent(tx, command.accountId, command.connectionId)
                        ?: persistenceError("생성한 활성 connection을 조회할 수 없습니다.")
                AccountBusinessConnectionCreationOutcome.Accepted(current, replayed = false)
            }
        } catch (_: DataAccessException) {
            persistenceError("사업자 연결을 저장할 수 없습니다.")
        }

    override fun findCurrent(accountId: Long): AccountBusinessConnectionCurrentRecord? {
        require(accountId > 0L) { "Business connection account ID must be positive" }
        return try {
            profileQuery.findCurrent(dsl, accountId, null)
        } catch (_: DataAccessException) {
            persistenceError("현재 사업자 연결을 조회할 수 없습니다.")
        }
    }

    override fun clearCurrent(command: ClearAccountBusinessConnectionPersistenceCommand): AccountBusinessConnectionClearOutcome =
        try {
            dsl.transactionResult { configuration ->
                val tx = DSL.using(configuration)
                val accountStatus =
                    tx.lockAccountStatus(command.accountId)
                        ?: return@transactionResult AccountBusinessConnectionClearOutcome.AccountNotActive
                if (accountStatus != AccountStatus.ACTIVE.name) {
                    return@transactionResult AccountBusinessConnectionClearOutcome.AccountNotActive
                }
                val locked =
                    tx.findActiveConnection(command.accountId, forUpdate = true)
                        ?: return@transactionResult AccountBusinessConnectionClearOutcome.NotConnected
                val connectionId = required(locked.id, "해제할 connection ID가 없습니다.")
                // 조회와 해제 사이에 다른 탭에서 만든 연결이 바뀌지 않도록 잠근 행에서 ID를 대조한다.
                if (command.expectedConnectionId != null && command.expectedConnectionId != connectionId) {
                    return@transactionResult AccountBusinessConnectionClearOutcome.ActiveConnectionConflict
                }

                tx
                    .deleteFrom(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS)
                    .where(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.CONNECTION_ID.eq(connectionId))
                    .execute()
                val signupRun =
                    signupRunSupport.lock(tx, connectionId)
                        ?: persistenceError("활성 connection의 가입 프로필 보강 run이 없습니다.")
                signupRunSupport.cancelActive(tx, signupRun, command.clearedAt)
                val cancelledJobs =
                    tx
                        .update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.CANCELLED.name)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, null as UUID?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, command.clearedAt)
                        .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, command.clearedAt)
                        .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID.eq(connectionId))
                        .and(
                            ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS.`in`(
                                AccountBusinessConnectionEnrichmentStatus.PENDING.name,
                                AccountBusinessConnectionEnrichmentStatus.PROCESSING.name,
                                AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT.name,
                            ),
                        ).execute()
                if (cancelledJobs !in 0..1) persistenceError("활성 connection의 legacy 보강 job 취소 건수가 올바르지 않습니다.")
                val transitioned =
                    tx
                        .update(ACCOUNT_BUSINESS_CONNECTIONS)
                        .set(ACCOUNT_BUSINESS_CONNECTIONS.STATUS, AccountBusinessConnectionStatus.CLEARED.name)
                        .set(ACCOUNT_BUSINESS_CONNECTIONS.CLEARED_AT, command.clearedAt)
                        .set(
                            ACCOUNT_BUSINESS_CONNECTIONS.CLEAR_REASON,
                            AccountBusinessConnectionClearReason.USER_DISCONNECTED.name,
                        ).set(ACCOUNT_BUSINESS_CONNECTIONS.UPDATED_AT, command.clearedAt)
                        .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
                        .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                        .execute()
                if (transitioned != 1) persistenceError("사업자 connection 해제 상태가 충돌했습니다.")
                val cleared =
                    tx
                        .selectFrom(ACCOUNT_BUSINESS_CONNECTIONS)
                        .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
                        .fetchOne()
                        ?.toDomain()
                        ?: persistenceError("해제한 connection을 조회할 수 없습니다.")
                AccountBusinessConnectionClearOutcome.Cleared(cleared)
            }
        } catch (_: DataAccessException) {
            persistenceError("사업자 연결을 해제할 수 없습니다.")
        }

    private fun DSLContext.lockAccountStatus(accountId: Long): String? =
        select(ACCOUNTS.STATUS)
            .from(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .forUpdate()
            .fetchOne(ACCOUNTS.STATUS)

    private fun DSLContext.findRequest(
        accountId: Long,
        idempotencyKey: UUID,
    ): Record? =
        selectFrom(ACCOUNT_BUSINESS_CONNECTION_REQUESTS)
            .where(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.ACCOUNT_ID.eq(accountId))
            .and(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .fetchOne()

    private fun DSLContext.hasActiveMembership(accountId: Long): Boolean =
        fetchExists(
            selectOne()
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name)),
        )

    private fun DSLContext.hasCompany(businessNumber: String): Boolean =
        fetchExists(selectOne().from(COMPANIES).where(COMPANIES.BUSINESS_NUMBER.eq(businessNumber)))

    private fun DSLContext.findActiveConnection(
        accountId: Long,
        forUpdate: Boolean = false,
    ): AccountBusinessConnectionsRecord? {
        val query =
            selectFrom(ACCOUNT_BUSINESS_CONNECTIONS)
                .where(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
                .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
        return if (forUpdate) query.forUpdate().fetchOne() else query.fetchOne()
    }

    private fun DSLContext.insertRequest(
        command: CreateAccountBusinessConnectionPersistenceCommand,
        connectionId: UUID,
    ) {
        insertInto(ACCOUNT_BUSINESS_CONNECTION_REQUESTS)
            .set(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
            .set(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.BUSINESS_NUMBER, command.businessNumber.value)
            .set(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.REQUEST_DIGEST, command.requestDigest.value)
            .set(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.CONNECTION_ID, connectionId)
            .set(ACCOUNT_BUSINESS_CONNECTION_REQUESTS.CREATED_AT, command.connectedAt)
            .execute()
    }

    private fun AccountBusinessConnectionsRecord.toDomain(): AccountBusinessConnection =
        AccountBusinessConnection(
            id = required(id, "connection ID가 없습니다."),
            accountId = required(accountId, "connection Account ID가 없습니다."),
            businessNumber = BusinessNumber(required(businessNumber, "connection 사업자번호가 없습니다.").trim()),
            status = enumValue(status, "connection 상태가 없습니다."),
            source = enumValue(source, "connection 출처가 없습니다."),
            connectedAt = required(connectedAt, "connection 연결 시각이 없습니다."),
            claimedAt = claimedAt,
            clearedAt = clearedAt,
            clearReason = clearReason?.let(AccountBusinessConnectionClearReason::valueOf),
            createdAt = required(createdAt, "connection 생성 시각이 없습니다."),
            updatedAt = required(updatedAt, "connection 수정 시각이 없습니다."),
        )

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = enumValueOf(required(value, message))

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
