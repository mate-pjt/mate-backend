package kr.co.mate.mate_api.application.port.out.account.exception

import kr.co.mate.mate_api.domain.common.vo.Email

/** accounts_email_key 위반만 가입 이메일 중복으로 전달하는 영속성 기술 예외다. */
class AccountEmailConflictException(
    val email: Email,
    cause: Throwable,
) : RuntimeException("이미 저장된 계정 이메일입니다.", cause)
