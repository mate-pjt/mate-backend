package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.exception.AccountEmailConflictException
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.SignupGrantPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.SignupGrantUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.SignupGrantRecord
import kr.co.mate.mate_api.domain.account.entity.Account
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.entity.AccountLoginSession
import kr.co.mate.mate_api.domain.auth.entity.SignupGrant
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 가입 권한 재검증부터 Account·WEB session·JWT 생성과 grant 소비까지 하나의 transaction으로 처리한다. */
@Service
class SignupTransactionService(
    private val signupGrantPort: SignupGrantPort,
    private val accountPort: AccountPort,
    private val loginSessionPort: AccountLoginSessionPort,
    private val accessTokenIssuerPort: AccessTokenIssuerPort,
    private val properties: AuthenticationProperties,
    private val clock: Clock,
) {
    /** 잠근 grant를 최신 시각으로 재검증하고 가입에 필요한 모든 저장과 JWT 발급을 원자적으로 완료한다. */
    @Transactional
    fun signup(prepared: PreparedSignup): SignupResult {
        val transactionNow = OffsetDateTime.now(clock)
        val grant =
            signupGrantPort.findByTokenDigestForUpdate(prepared.signupTokenDigest)
                ?: throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
        requireUsableGrant(grant, transactionNow)

        val account =
            Account(
                email = grant.email,
                passwordHash = prepared.passwordHash.value,
                emailVerifiedAt = grant.issuedAt,
                status = AccountStatus.ACTIVE,
            )
        val savedAccount =
            try {
                accountPort.insert(
                    AccountInsertCommand(
                        email = account.email,
                        passwordHash = account.passwordHash,
                        name = account.name,
                        mobilePhone = account.mobilePhone,
                        profileImageUrl = account.profileImageUrl,
                        emailVerifiedAt = account.emailVerifiedAt,
                        twoFactorEnabled = account.twoFactorEnabled,
                        status = account.status,
                        createdAt = transactionNow,
                    ),
                )
            } catch (_: AccountEmailConflictException) {
                throw MateException(AuthenticationErrorCode.EMAIL_ALREADY_REGISTERED)
            }

        check(prepared.refreshToken.sessionId == prepared.sessionId) { "Refresh token session ID가 가입 session ID와 다릅니다." }
        val refreshExpiresAt = transactionNow.plus(properties.refreshSessionValidity)
        val session =
            AccountLoginSession(
                accountId = savedAccount.id,
                clientType = AuthClientType.WEB,
                refreshTokenDigest = prepared.refreshToken.digest,
                refreshExpiresAt = refreshExpiresAt,
                lastRefreshedAt = transactionNow,
                createdAt = transactionNow,
            )
        loginSessionPort.insert(
            AccountLoginSessionInsertCommand(
                id = prepared.sessionId,
                accountId = session.accountId,
                clientType = session.clientType,
                refreshTokenDigest = session.refreshTokenDigest,
                refreshExpiresAt = session.refreshExpiresAt,
                lastRefreshedAt = session.lastRefreshedAt,
                revokedAt = session.revokedAt,
                revokeReason = session.revokeReason,
                replacedBySessionId = session.replacedBySessionId,
                createdAt = session.createdAt,
            ),
        )
        val accessToken =
            accessTokenIssuerPort.issue(
                AccessTokenIssueCommand(savedAccount.id, prepared.sessionId, transactionNow),
            )

        val grantDomain = grant.toDomain()
        grantDomain.consume(transactionNow)
        if (!signupGrantPort.update(
                SignupGrantUpdateCommand(
                    id = grant.id,
                    tokenDigest = grantDomain.tokenDigest,
                    consumedAt = grantDomain.consumedAt,
                    invalidatedAt = grantDomain.invalidatedAt,
                    updatedAt = transactionNow,
                ),
            )
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        return SignupResult(
            accountId = savedAccount.id,
            email = savedAccount.email,
            loginSessionId = prepared.sessionId,
            accessToken = AuthenticationAccessToken(accessToken.value, accessToken.expiresAt),
            refreshToken = BrowserRefreshToken(prepared.refreshToken.sessionId, prepared.refreshToken.value),
            refreshExpiresAt = refreshExpiresAt,
        )
    }

    /** transaction에서 다시 읽은 grant의 상태·만료·digest가 예비 검증 이후에도 유효한지 확인한다. */
    private fun requireUsableGrant(
        grant: SignupGrantRecord,
        now: OffsetDateTime,
    ) {
        if (grant.status != SignupGrantStatus.ACTIVE || grant.tokenDigest.isNullOrBlank() || now.isBefore(grant.issuedAt)) {
            throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_INVALID)
        }
        if (!now.isBefore(grant.expiresAt)) {
            throw MateException(AuthenticationErrorCode.SIGNUP_GRANT_EXPIRED)
        }
    }

    /** DB 가입 권한 행을 일회 소비 전이를 수행할 도메인 객체로 복원한다. */
    private fun SignupGrantRecord.toDomain(): SignupGrant =
        SignupGrant(verificationChallengeId, email, tokenDigest, issuedAt, expiresAt, consumedAt, invalidatedAt)
}
