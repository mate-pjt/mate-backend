package kr.co.mate.mate_api.application.port.out.adminauth

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import java.time.OffsetDateTime
import java.util.UUID

/** 관리자 화면 로그인 세션을 저장하고, 세션과 그 관리자 계정을 함께 읽는다. */
interface AdminSessionPort {
    /**
     * 로그인할 수 있는 관리자 계정을 이메일로 찾는다.
     * @param email 앞뒤 공백을 지우고 소문자로 바꾼 로그인 이메일
     * @return 사용 중(ACTIVE)인 계정. 없거나 사용 중지된 계정이면 null
     */
    fun findActiveAccountByEmail(email: String): AdminAccount?

    /**
     * 새 관리자 세션을 저장한다. 쿠키 원문은 받지 않고 검증값만 저장한다.
     * @param session 세션 ID, 계정, 쿠키 검증값과 발급·만료 시각
     */
    fun insert(session: NewAdminSession)

    /**
     * 요청 시점에 쓸 수 있는 세션과 그 계정을 읽는다. 계정 역할은 매번 저장소에서 새로 읽는다.
     * @param sessionId 쿠키에 담긴 세션 ID
     * @param now 만료 판단 기준 시각. 만료 시각과 같으면 이미 끝난 세션이다.
     * @return 끝나지 않았고 계정이 사용 중인 세션. 없거나 만료·종료됐거나 계정이 사용 중지됐으면 null
     */
    fun findUsable(
        sessionId: UUID,
        now: OffsetDateTime,
    ): StoredAdminSession?

    /**
     * 세션 하나를 끝낸다. 이미 끝난 세션은 그대로 둔다.
     * @param sessionId 끝낼 세션 ID
     * @param now 종료 시각
     */
    fun revoke(
        sessionId: UUID,
        now: OffsetDateTime,
    )

    /**
     * 한 계정의 열린 세션을 모두 끝낸다. 계정을 사용 중지할 때 같은 거래에서 불러, 다시 사용으로 바꿔도 옛 세션이 살아나지 않게 한다.
     * @param adminAccountId 세션을 끝낼 관리자 계정 ID
     * @param now 종료 시각. 이보다 늦게 만들어진 세션은 만든 시각으로 끝낸다
     */
    fun revokeAllForAccount(
        adminAccountId: Long,
        now: OffsetDateTime,
    )
}

/** 새로 저장할 관리자 세션이다. tokenDigest는 쿠키 원문의 SHA-256 검증값이다. */
class NewAdminSession(
    val id: UUID,
    val adminAccountId: Long,
    val tokenDigest: String,
    val createdAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
) {
    /** 검증값이 로그에 남지 않게 한다. */
    override fun toString(): String = "NewAdminSession(id=$id, adminAccountId=$adminAccountId, tokenDigest=[REDACTED])"
}

/** 쓸 수 있는 관리자 세션의 검증값과 지금 읽은 관리자 계정이다. */
class StoredAdminSession(
    val id: UUID,
    val tokenDigest: String,
    val account: AdminAccount,
) {
    /** 검증값이 로그에 남지 않게 한다. */
    override fun toString(): String = "StoredAdminSession(id=$id, accountId=${account.id}, tokenDigest=[REDACTED])"
}
