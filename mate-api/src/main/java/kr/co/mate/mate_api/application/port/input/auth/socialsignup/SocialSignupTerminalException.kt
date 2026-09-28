package kr.co.mate.mate_api.application.port.input.auth.socialsignup

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode

/** 가입 요청을 계속할 수 없는 만료·소비·형식 오류다. 오류만으로 브라우저 쿠키를 삭제하지 않는다. */
class SocialSignupTerminalException(
    val errorCode: AuthenticationErrorCode,
) : RuntimeException(errorCode.message)
