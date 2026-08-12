package kr.co.mate.mate_api.application.port.input.auth

/** 일회용 가입 권한과 비밀번호로 Account와 자동 로그인 session을 생성한다. */
interface SignupUseCase {
    /** 가입 권한을 소비하고 Account·WEB session·access/refresh credential을 함께 생성한다. */
    fun signup(command: SignupCommand): SignupResult
}
