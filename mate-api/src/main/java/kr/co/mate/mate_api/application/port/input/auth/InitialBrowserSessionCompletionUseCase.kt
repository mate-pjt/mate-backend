package kr.co.mate.mate_api.application.port.input.auth

import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import java.util.UUID

/** Google 인증 결과와 기존 시도 쿠키로 우리 서비스의 로그인 세션을 한 번 발급하는 입력 경계다. */
fun interface InitialBrowserSessionCompletionUseCase {
    /**
     * 인증된 회원·브라우저·시작 프론트가 모두 일치하는 시도를 소비하고 세션과 토큰을 발급한다.
     *
     * 새 세션 발급과 시도 소비는 원자적이다. 만료 시각에 도달하면 거절하며, 중복 완료는
     * SESSION_INVALID로 거절해 이미 발급한 세션을 교체하지 않는다. 원문 토큰을 저장하지
     * 않으므로 성공 응답을 잃은 브라우저는 새 Google 로그인을 시작해야 한다.
     *
     * @param command 공개 시도 ID, 해당 브라우저 비밀값, 완료 요청을 보낸 프론트 Origin
     * @return 새 Access Token·Refresh Token과 회원·활성 회사 문맥
     * @throws kr.co.mate.mate_api.global.exception.MateException 시도·쿠키·인증 결과·만료·소비 상태 오류는
     * SESSION_INVALID, 미허용 또는 시작 프론트와 다른 Origin은 INVALID_REQUEST_ORIGIN,
     * 비활성 회원은 AUTHENTICATION_ACCOUNT_NOT_ACTIVE
     */
    fun complete(command: InitialBrowserSessionCompletionCommand): LoginResult
}

/** 완료할 로그인 시도와, 그 시도를 시작한 브라우저·프론트의 확인값이다. */
class InitialBrowserSessionCompletionCommand(
    val flowId: UUID,
    val browserBinding: String?,
    val requestOrigin: String,
    val provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
) {
    /**
     * 브라우저 비밀값을 로그에 노출하지 않는다.
     * @return 시도 ID와 비밀값 숨김 표시만 포함한 문자열
     */
    override fun toString(): String = "InitialBrowserSessionCompletionCommand(flowId=$flowId, browserBinding=[REDACTED])"
}
