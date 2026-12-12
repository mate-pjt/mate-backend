package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginSession
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.application.port.out.adminauth.NewAdminSession
import kr.co.mate.mate_api.application.port.out.adminauth.StoredAdminSession
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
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
    private val properties: AdminAuthProperties,
    private val clock: Clock,
) : AdminSessionUseCase {
    /** 계정을 공유 잠금으로 읽은 뒤 세션을 저장한다. 같은 계정의 사용 중지 거래와 순서가 맞춰진다(adapter 설명 참고). */
    @Transactional
    override fun issue(email: String): AdminLoginSession? {
        val account = sessions.findActiveAccountByEmail(email) ?: return null
        val now = OffsetDateTime.now(clock)
        val token = secrets.generateRefreshToken(UUID.randomUUID())
        val expiresAt = now.plus(properties.sessionValidity)
        sessions.insert(NewAdminSession(token.sessionId, account.id, token.digest, now, expiresAt))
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
