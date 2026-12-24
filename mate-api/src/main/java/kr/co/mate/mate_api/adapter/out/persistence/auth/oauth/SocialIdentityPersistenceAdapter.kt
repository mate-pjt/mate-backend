package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityRecord
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountSocialIdentitiesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** jOOQ로 provider subject identity와 로그인 제공자가 마지막으로 준 이메일을 함께 저장한다. */
@Repository
class SocialIdentityPersistenceAdapter(
    private val dsl: DSLContext,
) : SocialIdentityPort {
    /** email 조건 없이 provider와 subject unique key로 identity를 조회한다. */
    override fun findByProviderAndSubject(
        provider: SocialAuthProvider,
        subject: SocialSubject,
    ): SocialIdentityRecord? =
        findOne(
            ACCOUNT_SOCIAL_IDENTITIES.PROVIDER
                .eq(provider.name)
                .and(ACCOUNT_SOCIAL_IDENTITIES.SUBJECT.eq(subject.value)),
        )

    override fun findMembershipEmail(accountId: Long): Email? =
        dsl
            .select(membershipEmailOf(DSL.value(accountId)))
            .fetchOne()
            ?.value1()
            ?.let(Email::of)

    override fun findAccountIdsByMembershipEmail(email: Email): List<Long> {
        val accountIdsByProvider =
            dsl
                .select(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER, ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID)
                .from(ACCOUNT_SOCIAL_IDENTITIES)
                .where(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER.`in`(SocialAuthProvider.MEMBERSHIP_EMAIL_PRIORITY.map { it.name }))
                .and(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL.eq(email.value))
                .and(membershipEmailOf(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID).eq(email.value))
                .orderBy(ACCOUNT_SOCIAL_IDENTITIES.ID.asc())
                .fetchGroups(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER, ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID)
        return SocialAuthProvider.MEMBERSHIP_EMAIL_PRIORITY
            .firstNotNullOfOrNull { accountIdsByProvider[it.name] }
            .orEmpty()
            .filterNotNull()
    }

    private fun findOne(condition: Condition): SocialIdentityRecord? =
        dsl
            .selectFrom(ACCOUNT_SOCIAL_IDENTITIES)
            .where(condition)
            .fetchOne()
            ?.let(::toRecord)

    private fun toRecord(record: AccountSocialIdentitiesRecord): SocialIdentityRecord =
        SocialIdentityRecord(
            id = required(record.id, "소셜 identity ID가 없습니다."),
            accountId = required(record.accountId, "소셜 identity Account ID가 없습니다."),
            provider = required(record.provider, "소셜 identity provider가 없습니다.").toProvider(),
            subject = required(record.subject, "소셜 identity subject가 없습니다.").toSubject(),
            createdAt = required(record.createdAt, "소셜 identity 생성 시각이 없습니다."),
            lastAuthenticatedAt = required(record.lastAuthenticatedAt, "소셜 identity 마지막 인증 시각이 없습니다."),
            lastVerifiedEmail = record.lastVerifiedEmail?.let(Email::of),
            lastVerifiedEmailAt = record.lastVerifiedEmailAt,
        )

    /** provider subject 또는 Account provider unique 충돌이면 false로 반환해 호출 transaction이 안정 오류로 rollback하게 한다. */
    override fun insertIfAbsent(command: SocialIdentityInsertCommand): Boolean =
        dsl
            .insertInto(ACCOUNT_SOCIAL_IDENTITIES)
            .set(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID, command.accountId)
            .set(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER, command.provider.name)
            .set(ACCOUNT_SOCIAL_IDENTITIES.SUBJECT, command.subject.value)
            .set(ACCOUNT_SOCIAL_IDENTITIES.CREATED_AT, command.authenticatedAt)
            .set(ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT, command.authenticatedAt)
            .set(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL, command.verifiedEmail.value)
            .set(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL_AT, command.verifiedEmailAt)
            .set(ACCOUNT_SOCIAL_IDENTITIES.UPDATED_AT, command.authenticatedAt)
            .onConflictDoNothing()
            .execute() == 1

    /** Google 응답에 확인 이메일이 없으면 이전 확인값을 지우지 않고 인증 시각만 갱신한다. */
    override fun updateAfterAuthentication(command: SocialIdentityAuthenticationCommand): Boolean {
        val newerAuthentication = ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT.le(command.authenticatedAt)
        val newerVerifiedEmail =
            ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL_AT
                .isNull
                .or(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL_AT.le(command.authenticatedAt))
        return when (
            val rows =
                dsl
                    .update(ACCOUNT_SOCIAL_IDENTITIES)
                    // callback 완료 순서가 뒤바뀌어도 더 예전 Google 정보가 최신 정보를 덮지 않게 DB에서 한 번에 결정한다.
                    .set(
                        ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT,
                        DSL
                            .case_()
                            .`when`(
                                newerAuthentication,
                                command.authenticatedAt,
                            ).otherwise(ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT),
                    ).apply {
                        command.verifiedEmail?.let { email ->
                            set(
                                ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL,
                                DSL
                                    .case_()
                                    .`when`(
                                        newerVerifiedEmail,
                                        email.value,
                                    ).otherwise(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL),
                            )
                            set(
                                ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL_AT,
                                DSL
                                    .case_()
                                    .`when`(
                                        newerVerifiedEmail,
                                        command.authenticatedAt,
                                    ).otherwise(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL_AT),
                            )
                        }
                    }.set(
                        ACCOUNT_SOCIAL_IDENTITIES.UPDATED_AT,
                        DSL.greatest(ACCOUNT_SOCIAL_IDENTITIES.UPDATED_AT, DSL.inline(command.authenticatedAt)),
                    ).where(ACCOUNT_SOCIAL_IDENTITIES.ID.eq(command.identityId))
                    .execute()
        ) {
            0 -> false
            1 -> true
            else -> persistenceError("소셜 identity 인증 결과 변경이 둘 이상의 행입니다. identityId=${command.identityId}, rows=$rows")
        }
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
