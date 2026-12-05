package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthenticatedAccountCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.generated.jooq.tables.records.OauthAuthorizationTransactionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.OAUTH_AUTHORIZATION_TRANSACTIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** jOOQ로 OAuth 요청의 일회용 claim과 terminal 상태 전이를 조건부 갱신한다. */
@Repository
class OAuthAuthorizationTransactionPersistenceAdapter(
    private val dsl: DSLContext,
) : OAuthAuthorizationTransactionPort {
    /** PENDING 요청과 암호화한 PKCE verifier를 저장하고 생성된 행을 반환한다. */
    override fun insert(command: OAuthAuthorizationInsertCommand): OAuthAuthorizationRecord =
        dsl
            .insertInto(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.ID, command.id)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.PROVIDER, command.provider.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATE_DIGEST, command.stateDigest)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.BROWSER_BINDING_DIGEST, command.browserBindingDigest)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.NONCE_DIGEST, command.nonceDigest)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.ENCRYPTED_PKCE_VERIFIER, command.encryptedPkceVerifier)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.RETURN_TO, command.returnTo)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.RETURN_ORIGIN, command.returnOrigin)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS, OAuthAuthorizationStatus.PENDING.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.ISSUED_AT, command.issuedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.EXPIRES_AT, command.expiresAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.PURPOSE, command.purpose.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.CREATED_AT, command.issuedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, command.issuedAt)
            .returning()
            .fetchOne()
            ?.toRecord()
            ?: persistenceError("OAuth 요청 저장 결과를 반환받지 못했습니다.")

    /** callback state digest가 일치하는 요청을 claim transaction 동안 잠근다. */
    override fun findByStateDigestForUpdate(stateDigest: String): OAuthAuthorizationRecord? =
        dsl
            .selectFrom(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.STATE_DIGEST.eq(stateDigest))
            .forUpdate()
            .fetchOne()
            ?.toRecord()

    /** 외부 검증 뒤 요청 완료 여부를 결정하는 동안 ID로 잠근다. */
    override fun findByIdForUpdate(transactionId: UUID): OAuthAuthorizationRecord? =
        dsl
            .selectFrom(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.eq(transactionId))
            .forUpdate()
            .fetchOne()
            ?.toRecord()

    /** PENDING인 한 행만 CLAIMED로 바꾸며 PKCE 암호문을 같은 SQL에서 지운다. */
    override fun markClaimed(
        transactionId: UUID,
        claimedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS, OAuthAuthorizationStatus.CLAIMED.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.ENCRYPTED_PKCE_VERIFIER, null as String?)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.CLAIMED_AT, claimedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, claimedAt)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.eq(transactionId))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.PENDING.name))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.ENCRYPTED_PKCE_VERIFIER.isNotNull)
            .execute()
            .singleRowChanged("OAuth 요청 claim", transactionId)

    /** CLAIMED인 한 행만 성공 완료한다. */
    override fun markCompleted(
        transactionId: UUID,
        completedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS, OAuthAuthorizationStatus.COMPLETED.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.COMPLETED_AT, completedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, completedAt)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.eq(transactionId))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.CLAIMED.name))
            .execute()
            .singleRowChanged("OAuth 요청 완료", transactionId)

    /** 인증 결과와 만료를 CLAIMED 조건부 갱신으로 함께 저장해 콜백 재실행을 막는다. */
    override fun markAuthenticated(command: OAuthAuthenticatedAccountCommand): Boolean =
        dsl
            .update(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS, OAuthAuthorizationStatus.COMPLETED.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.COMPLETED_AT, command.authenticatedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.AUTHENTICATED_ACCOUNT_ID, command.accountId)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETION_EXPIRES_AT, command.completionExpiresAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, command.authenticatedAt)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.eq(command.transactionId))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.CLAIMED.name))
            .execute()
            .singleRowChanged("OAuth 인증 결과 저장", command.transactionId)

    /** 잠금 아래에서도 조건부 갱신을 적용해 만료·중복 소비를 DB 경계에서 거부한다. */
    override fun consumeSessionCompletion(
        transactionId: UUID,
        completedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETED_AT, completedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, completedAt)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.eq(transactionId))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.COMPLETED.name))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.AUTHENTICATED_ACCOUNT_ID.isNotNull)
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETION_EXPIRES_AT.gt(completedAt))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.SESSION_COMPLETED_AT.isNull)
            .execute()
            .singleRowChanged("OAuth 세션 발급 완료", transactionId)

    /** CLAIMED인 한 행만 실패 terminal 상태로 바꾼다. */
    override fun markFailed(
        transactionId: UUID,
        failedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(OAUTH_AUTHORIZATION_TRANSACTIONS)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS, OAuthAuthorizationStatus.FAILED.name)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.FAILED_AT, failedAt)
            .set(OAUTH_AUTHORIZATION_TRANSACTIONS.UPDATED_AT, failedAt)
            .where(OAUTH_AUTHORIZATION_TRANSACTIONS.ID.eq(transactionId))
            .and(OAUTH_AUTHORIZATION_TRANSACTIONS.STATUS.eq(OAuthAuthorizationStatus.CLAIMED.name))
            .execute()
            .singleRowChanged("OAuth 요청 실패", transactionId)

    /** jOOQ 저장 행을 application record로 변환하면서 필수 DB 값을 검증한다. */
    private fun OauthAuthorizationTransactionsRecord.toRecord(): OAuthAuthorizationRecord =
        OAuthAuthorizationRecord(
            id = required(id, "OAuth 요청 ID가 없습니다."),
            provider = required(provider, "OAuth provider가 없습니다.").toProvider(),
            stateDigest = required(stateDigest, "OAuth state digest가 없습니다."),
            browserBindingDigest = required(browserBindingDigest, "OAuth browser binding digest가 없습니다."),
            nonceDigest = required(nonceDigest, "OAuth nonce digest가 없습니다."),
            encryptedPkceVerifier = encryptedPkceVerifier,
            returnTo = required(returnTo, "OAuth returnTo가 없습니다."),
            returnOrigin = required(returnOrigin, "Oauth returnOrigin이 없습니다."),
            status = required(status, "OAuth 요청 상태가 없습니다.").toStatus(),
            issuedAt = required(issuedAt, "OAuth 요청 발급 시각이 없습니다."),
            expiresAt = required(expiresAt, "OAuth 요청 만료 시각이 없습니다."),
            claimedAt = claimedAt,
            completedAt = completedAt,
            failedAt = failedAt,
            authenticatedAccountId = authenticatedAccountId,
            sessionCompletionExpiresAt = sessionCompletionExpiresAt,
            sessionCompletedAt = sessionCompletedAt,
            purpose = required(purpose, "OAuth 요청 목적이 없습니다.").toPurpose(),
        )

    /** 조건부 갱신이 0행이면 경쟁에서 선점된 것으로, 2행 이상이면 저장 손상으로 구분한다. */
    private fun Int.singleRowChanged(
        operation: String,
        transactionId: UUID,
    ): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("$operation 결과가 둘 이상의 행입니다. transactionId=$transactionId, rows=$this")
        }

    /** DB provider 문자열을 지원하는 enum으로 제한한다. */
    private fun String.toProvider(): SocialAuthProvider =
        runCatching { SocialAuthProvider.valueOf(this) }
            .getOrElse { persistenceError("저장된 OAuth provider가 올바르지 않습니다. provider=$this") }

    /** DB 상태 문자열을 지원하는 OAuth 상태로 제한한다. */
    private fun String.toStatus(): OAuthAuthorizationStatus =
        runCatching { OAuthAuthorizationStatus.valueOf(this) }
            .getOrElse { persistenceError("저장된 OAuth 요청 상태가 올바르지 않습니다. status=$this") }

    /** DB 목적 문자열을 지원하는 로그인 종류로 제한한다. */
    private fun String.toPurpose(): OAuthAuthorizationPurpose =
        runCatching { OAuthAuthorizationPurpose.valueOf(this) }
            .getOrElse { persistenceError("저장된 OAuth 요청 목적이 올바르지 않습니다. purpose=$this") }

    /** nullable jOOQ 값을 필수 저장값으로 변환한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 스키마 불변식과 다른 결과를 공통 내부 오류로 바꾼다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
