package kr.co.mate.mate_api.application.port.input.auth.socialsignup

import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode

/** 브라우저가 보유한 가입 cookie를 삭제해야 하는 만료·소비·형식 오류다. */
class SocialSignupTerminalException(
    val errorCode: AuthenticationErrorCode,
) : RuntimeException(errorCode.message)
