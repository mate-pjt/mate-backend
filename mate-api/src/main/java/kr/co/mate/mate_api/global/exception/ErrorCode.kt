package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

interface ErrorCode {
    val code: String
    val message: String
    val httpStatus: HttpStatus

    val messageKey: String
        get() = "error.$code"
}
