package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityRecord
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** jOOQ로 provider subject를 직접 조회하고 성공 인증 시각만 갱신한다. */
@Repository
class SocialIdentityPersistenceAdapter(
    private val dsl: DSLContext,
) : SocialIdentityPort {
    /** email 조건 없이 provider와 subject unique key로 identity를 조회한다. */
    override fun findByProviderAndSubject(
        provider: SocialAuthProvider,
        subject: SocialSubject,
    ): SocialIdentityRecord? =
        dsl
            .selectFrom(ACCOUNT_SOCIAL_IDENTITIES)
            .where(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER.eq(provider.name))
            .and(ACCOUNT_SOCIAL_IDENTITIES.SUBJECT.eq(subject.value))
            .fetchOne()
            ?.let { record ->
                SocialIdentityRecord(
                    id = required(record.id, "소셜 identity ID가 없습니다."),
                    accountId = required(record.accountId, "소셜 identity Account ID가 없습니다."),
                    provider = required(record.provider, "소셜 identity provider가 없습니다.").toProvider(),
                    subject = required(record.subject, "소셜 identity subject가 없습니다.").toSubject(),
                    createdAt = required(record.createdAt, "소셜 identity 생성 시각이 없습니다."),
                    lastAuthenticatedAt = required(record.lastAuthenticatedAt, "소셜 identity 마지막 인증 시각이 없습니다."),
                )
            }

    /** provider subject 또는 Account provider unique 충돌이면 false로 반환해 호출 transaction이 안정 오류로 rollback하게 한다. */
    override fun insertIfAbsent(command: SocialIdentityInsertCommand): Boolean =
        dsl
            .insertInto(ACCOUNT_SOCIAL_IDENTITIES)
            .set(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER, command.provider.name)
            .set(ACCOUNT_SOCIAL_IDENTITIES.SUBJECT, command.subject.value)
            .set(ACCOUNT_SOCIAL_IDENTITIES.CREATED_AT, command.authenticatedAt)
            .set(ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT, command.authenticatedAt)
            .set(ACCOUNT_SOCIAL_IDENTITIES.UPDATED_AT, command.authenticatedAt)
            .onConflictDoNothing()
            .execute() == 1

    /** 한 identity의 마지막 인증 시각과 수정 시각을 함께 갱신한다. */
    override fun updateLastAuthenticatedAt(
        identityId: Long,
        authenticatedAt: OffsetDateTime,
    ): Boolean =
        when (
            val rows =
                dsl
                    .update(ACCOUNT_SOCIAL_IDENTITIES)
                    .set(ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT, authenticatedAt)
                    .set(ACCOUNT_SOCIAL_IDENTITIES.UPDATED_AT, authenticatedAt)
                    .where(ACCOUNT_SOCIAL_IDENTITIES.ID.eq(identityId))
                    .execute()
        ) {
            0 -> false
            1 -> true
            else -> persistenceError("소셜 identity 인증 시각 변경 결과가 둘 이상의 행입니다. identityId=$identityId, rows=$rows")
        }

    /** 알 수 없는 provider 저장값을 내부 오류로 변환한다. */
    private fun String.toProvider(): SocialAuthProvider =
        runCatching { SocialAuthProvider.valueOf(this) }
            .getOrElse { persistenceError("저장된 소셜 identity provider가 올바르지 않습니다. provider=$this") }

    /** 저장된 subject가 domain 불변식을 어긴 경우 인증 실패로 위장하지 않고 저장 오류로 구분한다. */
    private fun String.toSubject(): SocialSubject =
        runCatching { SocialSubject.of(this) }
            .getOrElse { persistenceError("저장된 소셜 identity subject가 올바르지 않습니다.") }

    /** nullable jOOQ 값을 필수 저장값으로 변환한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 스키마 불변식과 다른 결과를 공통 내부 오류로 바꾼다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
