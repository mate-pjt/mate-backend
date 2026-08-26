package kr.co.mate.mate_api.application.port.out.auth.oauth

import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime

/** 외부 인증 제공자의 subject와 Account 연결을 이메일과 독립적으로 조회·갱신한다. */
interface SocialIdentityPort {
    /** provider와 subject가 정확히 일치하는 identity만 조회한다. */
    fun findByProviderAndSubject(
        provider: SocialAuthProvider,
        subject: SocialSubject,
    ): SocialIdentityRecord?

    /** Account의 특정 provider identity를 가입 신청 화면에 필요한 확인 이메일과 함께 조회한다. */
    fun findByAccountIdAndProvider(
        accountId: Long,
        provider: SocialAuthProvider,
    ): SocialIdentityRecord?

    /** 확인 이메일은 로그인 key가 아니므로 같은 snapshot과 일치하는 identity 전체를 반환한다. */
    fun findAllByProviderAndVerifiedEmail(
        provider: SocialAuthProvider,
        verifiedEmail: Email,
    ): List<SocialIdentityRecord>

    /** 신규 Account와 provider subject 연결을 unique 충돌 시 예외 없이 거부한다. */
    fun insertIfAbsent(command: SocialIdentityInsertCommand): Boolean

    /** 성공한 Google 인증 시각을 갱신하고 새 확인 이메일이 있으면 마지막 확인값도 교체한다. */
    fun updateAfterAuthentication(command: SocialIdentityAuthenticationCommand): Boolean
}

/** 신규 Account에 연결할 외부 provider identity와 최초 인증 시각이다. */
data class SocialIdentityInsertCommand(
    val accountId: Long,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    val authenticatedAt: OffsetDateTime,
    val verifiedEmail: Email,
    val verifiedEmailAt: OffsetDateTime,
)

/** 기존 identity에 반영할 인증 시각과 이번 Google 응답의 선택 확인 이메일이다. */
data class SocialIdentityAuthenticationCommand(
    val identityId: Long,
    val authenticatedAt: OffsetDateTime,
    val verifiedEmail: Email?,
)

/** Account에 연결된 provider subject와 마지막 인증 시각이다. */
data class SocialIdentityRecord(
    val id: Long,
    val accountId: Long,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    val createdAt: OffsetDateTime,
    val lastAuthenticatedAt: OffsetDateTime,
    val lastVerifiedEmail: Email?,
    val lastVerifiedEmailAt: OffsetDateTime?,
)
