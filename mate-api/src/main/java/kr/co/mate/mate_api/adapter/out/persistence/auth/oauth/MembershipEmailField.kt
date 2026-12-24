package kr.co.mate.mate_api.adapter.out.persistence.auth.oauth

import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import org.jooq.Field
import org.jooq.impl.DSL

/**
 * 계정마다 회사 초대·소속 신청에 쓰는 이메일 하나를 고르는 SQL 값이다.
 * 계정에 제공자가 여러 개여도 [SocialAuthProvider.MEMBERSHIP_EMAIL_PRIORITY] 순서의 첫 이메일만 나와 조회 행이 늘지 않는다.
 * 제공자마다 계정에 하나만 연결되므로(uq_account_social_identities_account_provider) 결과가 항상 같다.
 * @param accountId 이메일을 고를 계정. 바깥 조회의 계정 ID 열이나 고정 값이며 null이면 결과도 null이다.
 * @return 고른 이메일. 저장된 이메일이 없으면 null이다.
 */
internal fun membershipEmailOf(accountId: Field<Long?>): Field<String?> {
    val identities = ACCOUNT_SOCIAL_IDENTITIES.`as`("membership_email_identities")
    val providers = SocialAuthProvider.MEMBERSHIP_EMAIL_PRIORITY.map { it.name }
    return DSL.field(
        DSL
            .select(identities.LAST_VERIFIED_EMAIL)
            .from(identities)
            .where(identities.ACCOUNT_ID.eq(accountId))
            .and(identities.PROVIDER.`in`(providers))
            .and(identities.LAST_VERIFIED_EMAIL.isNotNull)
            .orderBy(identities.PROVIDER.sortAsc(providers))
            .limit(1),
    )
}
