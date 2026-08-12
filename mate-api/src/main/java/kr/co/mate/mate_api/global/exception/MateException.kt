package kr.co.mate.mate_api.global.exception

/** 비즈니스 오류 코드와 선택적인 재시도 대기시간을 전달하는 공통 예외다. */
class MateException : RuntimeException {
    val errorCode: ErrorCode
    val retryAfterSeconds: Long?

    constructor(errorCode: ErrorCode) : super(errorCode.message) {
        this.errorCode = errorCode
        retryAfterSeconds = null
    }

    constructor(errorCode: ErrorCode, detail: String) : super(detail) {
        this.errorCode = errorCode
        retryAfterSeconds = null
    }

    constructor(errorCode: ErrorCode, retryAfterSeconds: Long) : super(errorCode.message) {
        require(retryAfterSeconds > 0)
        this.errorCode = errorCode
        this.retryAfterSeconds = retryAfterSeconds
    }
}
