package kr.co.mate.mate_api.application.port.input.testfixture

import kr.co.mate.mate_api.application.port.input.auth.LoginResult

/** 테스트 서버에서 정해 둔 테스트 계정으로 로그인 세션을 발급하는 입력 경계다. */
fun interface StartTestFixtureSessionUseCase {
    /**
     * 테스트 계정이 없으면 만들고, 그 계정의 기존 WEB 세션을 새 세션으로 바꾼다.
     *
     * @param accountKey 테스트 계정 키(T1·T2·T3)
     * @return 새 Access Token과 회원·활성 회사 문맥
     * @throws kr.co.mate.mate_api.global.exception.MateException 목록에 없는 키는 INVALID_INPUT_VALUE,
     * 비활성 테스트 계정은 AUTHENTICATION_ACCOUNT_NOT_ACTIVE
     */
    fun start(accountKey: String?): LoginResult
}
