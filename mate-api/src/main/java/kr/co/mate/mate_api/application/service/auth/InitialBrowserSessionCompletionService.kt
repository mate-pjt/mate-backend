package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.application.port.input.auth.LoginResult
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** completion cookie 형식과 session 조회 키를 transaction 밖에서 확인해 초기 session 완성을 조율한다. */
@Service
class InitialBrowserSessionCompletionService(
    private val secrets: AuthenticationSecretPort,
    private val sessions: AccountLoginSessionPort,
    private val transactions: InitialBrowserSessionCompletionTransactionService,
) : InitialBrowserSessionCompletionUseCase {
    /** 같은 credential 재요청도 회전 없이 검증할 수 있도록 원문과 digest를 분리해 transaction에 전달한다. */
    override fun complete(command: InitialBrowserSessionCompletionCommand): LoginResult {
        val raw = command.completionToken ?: invalidSession()
        val submitted = secrets.parseRefreshToken(raw) ?: invalidSession()
        val preview = sessions.findById(submitted.sessionId) ?: invalidSession()
        return transactions.complete(
            PreparedInitialBrowserSessionCompletion(
                preview.accountId,
                submitted,
                BrowserRefreshToken(submitted.sessionId, raw),
            ),
        )
    }

    /** completion credential을 외부에는 기존 session invalid 계약으로만 노출한다. */
    private fun invalidSession(): Nothing = throw MateException(AuthenticationErrorCode.SESSION_INVALID)
}
