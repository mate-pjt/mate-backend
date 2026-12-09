package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.config.properties.NaverOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.util.UUID

/** 시도 쿠키의 검증값과 새 토큰을 준비하고, 원자적인 로그인 완료 결과를 반환한다. */
@Service
class InitialBrowserSessionCompletionService(
    private val secrets: AuthenticationSecretPort,
    private val oauthSecrets: OAuthSecretPort,
    private val transactions: InitialBrowserSessionCompletionTransactionService,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
    private val naverProperties: NaverOAuthProperties = NaverOAuthProperties(),
) : InitialBrowserSessionCompletionUseCase {
    override fun complete(command: InitialBrowserSessionCompletionCommand): LoginResult {
        // 네이버가 꺼진 서버는 시도를 찾기 전에 미설정으로 응답한다.
        if (command.provider == SocialAuthProvider.NAVER && !naverProperties.enabled) {
            throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_NOT_CONFIGURED)
        }
        // 쿠키 원문은 저장하지 않고, 로그인 시도에 보관한 해시와 비교할 값으로 바꾼다.
        val raw = command.browserBinding ?: throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        val bindingDigest = oauthSecrets.digestBrowserBinding(raw)
        val refreshToken = secrets.generateRefreshToken(UUID.randomUUID())

        // 유효한 시도의 소비와 세션 발급을 하나의 트랜잭션으로 확정한다.
        val outcome =
            transactions.complete(
                PreparedInitialBrowserSessionCompletion(
                    command.flowId,
                    command.requestOrigin,
                    bindingDigest,
                    refreshToken,
                    command.provider,
                ),
            )
        val result = outcome.authentication
        auditPort.record(AuthenticationAuditEvent.LoginSucceeded(result.accountId, result.loginSessionId))
        outcome.replacedSessionId?.let { previous ->
            auditPort.record(AuthenticationAuditEvent.WebSessionReplaced(result.accountId, previous, result.loginSessionId))
        }
        return result
    }
}
