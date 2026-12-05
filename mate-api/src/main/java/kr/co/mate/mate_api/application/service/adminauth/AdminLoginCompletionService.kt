package kr.co.mate.mate_api.application.service.adminauth

import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginSession
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 관리자 로그인의 마지막 단계(세션 발급 + 로그인 시도 완료)를 한 거래로 묶는다.
 *
 * Google code 교환은 거래 밖에서 끝낸 뒤 부른다. 같은 클래스 안에서 부르면 거래가 걸리지 않으므로 별도 bean으로 둔다.
 */
@Service
class AdminLoginCompletionService(
    private val sessions: AdminSessionUseCase,
    private val authorizations: OAuthAuthorizationTransactionPort,
    private val clock: Clock,
) {
    /**
     * 확인된 이메일로 관리자 세션을 발급하고 로그인 시도를 완료로 바꾼다. 세션 발급은 이 거래에 합류한다.
     * @param transactionId 이번 콜백이 처리 중(CLAIMED)으로 바꾼 관리자 로그인 시도 ID
     * @param email Google이 확인한 이메일(소문자로 정규화된 값)
     * @return 발급한 세션. 사용 중인 관리자 계정이 아니면 null이며 아무것도 저장하지 않는다.
     * @throws MateException 시도가 이미 다른 상태로 끝나 완료로 바꾸지 못하면 OAUTH_REQUEST_INVALID. 이때 세션 저장도 되돌린다.
     */
    @Transactional
    fun complete(
        transactionId: UUID,
        email: String,
    ): AdminLoginSession? {
        val session = sessions.issue(email) ?: return null
        if (!authorizations.markCompleted(transactionId, OffsetDateTime.now(clock))) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        return session
    }
}
