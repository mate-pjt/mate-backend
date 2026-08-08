package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

enum class CompanyErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    COMPANY_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "CO001",
        "회사를 찾을 수 없습니다.",
    ),
}
