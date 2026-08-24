package kr.co.mate.mate_api.application.port.out.auth.oauth

import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import java.time.OffsetDateTime

/** 외부 인증 제공자의 subject와 Account 연결을 이메일과 독립적으로 조회·갱신한다. */
interface SocialIdentityPort {
    /** provider와 subject가 정확히 일치하는 identity만 조회한다. */
    fun findByProviderAndSubject(
        provider: SocialAuthProvider,
        subject: SocialSubject,
    ): SocialIdentityRecord?

    /** 신규 Account와 provider subject 연결을 unique 충돌 시 예외 없이 거부한다. */
    fun insertIfAbsent(command: SocialIdentityInsertCommand): Boolean

    /** 성공한 로그인 시각을 정확히 한 identity에 반영한다. */
    fun updateLastAuthenticatedAt(
        identityId: Long,
        authenticatedAt: OffsetDateTime,
    ): Boolean
}

/** 신규 Account에 연결할 외부 provider identity와 최초 인증 시각이다. */
data class SocialIdentityInsertCommand(
    val accountId: Long,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    val authenticatedAt: OffsetDateTime,
)

/** Account에 연결된 provider subject와 마지막 인증 시각이다. */
data class SocialIdentityRecord(
    val id: Long,
    val accountId: Long,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    val createdAt: OffsetDateTime,
    val lastAuthenticatedAt: OffsetDateTime,
)
