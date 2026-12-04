package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.application.port.out.adminauth.NewAdminSession
import kr.co.mate.mate_api.application.port.out.adminauth.StoredAdminSession
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 관리자 세션을 발급·확인·종료한다.
 *
 * 세션 쿠키는 "세션 ID.256비트 비밀값" 형식이고 DB에는 SHA-256 검증값만 둔다(사용자 refresh token과 같은 생성 규칙, 다른 표).
 */
@Service
class AdminSessionService(
    private val sessions: AdminSessionPort,
    private val secrets: AuthenticationSecretPort,
    private val oauthAuthorizations: OAuthAuthorizationTransactionPort,
    private val properties: AdminAuthProperties,
    private val clock: Clock,
) : AdminSessionUseCase {
    /**
     * Google로 확인한 이메일이 사용 중인 관리자 계정이면 세션을 만들고 로그인 시도를 완료로 바꾼다.
     *
     * 계정 확인, 세션 저장, 시도 완료를 한 거래로 묶어 셋 중 하나만 반영되는 일이 없게 한다.
     * @param transactionId 이번 콜백이 처리 중(CLAIMED)으로 바꾼 관리자 로그인 시도 ID
     * @param email Google이 확인한 이메일(소문자로 정규화된 값)
     * @return 발급한 세션 원문과 만료 시각. 사용 중인 관리자 계정이 아니면 null이며 아무것도 저장하지 않는다.
     * @throws MateException 시도가 이미 다른 상태로 끝나 완료로 바꾸지 못하면 OAUTH_REQUEST_INVALID(세션 저장도 취소된다)
     */
    @Transactional
    fun issue(
        transactionId: UUID,
        email: String,
    ): AdminLoginSession? {
        val account = sessions.findActiveAccountByEmail(email) ?: return null
        val now = OffsetDateTime.now(clock)
        val token = secrets.generateRefreshToken(UUID.randomUUID())
        val expiresAt = now.plus(properties.sessionValidity)
        sessions.insert(NewAdminSession(token.sessionId, account.id, token.digest, now, expiresAt))
        if (!oauthAuthorizations.markCompleted(transactionId, now)) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        return AdminLoginSession(token.value, expiresAt)
    }

    override fun authenticate(sessionToken: String): AdminAccount? = findMatching(sessionToken, OffsetDateTime.now(clock))?.account

    @Transactional
    override fun logout(sessionToken: String?) {
        val now = OffsetDateTime.now(clock)
        val session = sessionToken?.let { findMatching(it, now) } ?: return
        sessions.revoke(session.id, now)
    }

    /** 쿠키 형식을 확인하고, 세션 ID로 찾은 행의 검증값과 처리 시간이 일정한 방식으로 비교한다. 하나라도 틀리면 null이다. */
    private fun findMatching(
        sessionToken: String,
        now: OffsetDateTime,
    ): StoredAdminSession? {
        val parsed = secrets.parseRefreshToken(sessionToken) ?: return null
        val stored = sessions.findUsable(parsed.sessionId, now) ?: return null
        return stored.takeIf { secrets.matchesRefreshTokenDigest(parsed.digest, it.tokenDigest) }
    }
}

/** 새로 발급한 관리자 세션 원문과 절대 만료 시각이다. */
class AdminLoginSession(
    val token: String,
    val expiresAt: OffsetDateTime,
) {
    /** 세션 원문이 로그에 남지 않게 한다. */
    override fun toString(): String = "AdminLoginSession(token=[REDACTED], expiresAt=$expiresAt)"
}
