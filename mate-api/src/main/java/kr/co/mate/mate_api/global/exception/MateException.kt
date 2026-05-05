package kr.co.mate.mate_api.global.exception

class MateException : RuntimeException {
    val errorCode: ErrorCode

    constructor(errorCode: ErrorCode) : super(errorCode.message) {
        this.errorCode = errorCode
    }

    constructor(errorCode: ErrorCode, detail: String) : super(detail) {
        this.errorCode = errorCode
    }
}
