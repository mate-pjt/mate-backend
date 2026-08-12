package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenVerifierPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenVerifyCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** JWT 자체와 현재 WEB session·Account 상태를 함께 확인한다. */
@Service
class AccessAuthenticationService(
    private val verifierPort: AccessTokenVerifierPort,
    private val accountPort: AccountPort,
    private val loginSessionPort: AccountLoginSessionPort,
    private val clock: Clock,
) : AccessAuthenticationUseCase {
    /** 요청마다 Clock을 한 번 읽고 JWT, session, Account 순서로 인증한다. */
    override fun authenticate(command: AccessAuthenticationCommand): AccountPrincipal {
        val now = OffsetDateTime.now(clock)
        val claims = verifierPort.verify(AccessTokenVerifyCommand(command.accessToken, now))
        val session =
            loginSessionPort.findById(claims.loginSessionId)
                ?: throw MateException(AuthenticationErrorCode.SESSION_INVALID)

        val matchingSession =
            session.id == claims.loginSessionId &&
                session.accountId == claims.accountId &&
                session.clientType == AuthClientType.WEB
        if (!matchingSession) {
            throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        }
        if (session.revokeReason == AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN) {
            throw MateException(AuthenticationErrorCode.SESSION_REPLACED)
        }
        val activeSession =
            session.refreshTokenDigest != null &&
                session.revokedAt == null &&
                session.refreshExpiresAt.isAfter(now)
        if (!activeSession) {
            throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        }

        val account =
            accountPort.findAuthenticationStateById(claims.accountId)
                ?: throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        if (account.accountId != claims.accountId || account.status != AccountStatus.ACTIVE) {
            throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
        return AccountPrincipal(claims.accountId, claims.loginSessionId)
    }
}
