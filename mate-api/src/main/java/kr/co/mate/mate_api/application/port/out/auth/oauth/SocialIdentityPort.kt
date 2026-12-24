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

    /**
     * 계정이 회사 초대·소속 신청에 쓰는 이메일 하나를 고른다.
     * @param accountId 초대를 받거나 소속을 신청한 계정
     * @return 연결된 제공자 중 [SocialAuthProvider.MEMBERSHIP_EMAIL_PRIORITY]가 가장 앞선 이메일. 저장된 이메일이 없으면 null이다.
     */
    fun findMembershipEmail(accountId: Long): Email?

    /**
     * 초대받은 이메일을 [findMembershipEmail]로 쓰는 계정을 찾는다.
     * 같은 이메일로 Google 계정과 네이버 계정을 따로 만들 수 있으므로, 제공자 순서가 앞선 계정이 있으면 뒤의 계정은 뺀다.
     * @param email 초대받은 이메일
     * @return 같은 제공자에서 이메일이 일치한 계정 전체. 둘 이상이면 호출자가 한 사람으로 정할 수 없고, 없으면 빈 목록이다.
     */
    fun findAccountIdsByMembershipEmail(email: Email): List<Long>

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
