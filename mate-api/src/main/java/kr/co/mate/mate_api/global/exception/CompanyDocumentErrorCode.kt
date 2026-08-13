package kr.co.mate.mate_api.global.exception

import org.springframework.http.HttpStatus

/** 회사 문서 direct upload API가 외부에 제공하는 안전한 오류 계약이다. */
enum class CompanyDocumentErrorCode(
    override val httpStatus: HttpStatus,
    override val code: String,
    override val message: String,
) : ErrorCode {
    NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "COMPANY_DOCUMENT_NOT_FOUND",
        "회사 문서를 찾을 수 없습니다.",
    ),
    TYPE_NOT_ALLOWED(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        "COMPANY_DOCUMENT_TYPE_NOT_ALLOWED",
        "지원하지 않는 회사 문서 형식입니다.",
    ),
    TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "COMPANY_DOCUMENT_TOO_LARGE", "회사 문서는 10MB 이하여야 합니다."),
    UPLOAD_SESSION_EXPIRED(
        HttpStatus.CONFLICT,
        "COMPANY_DOCUMENT_UPLOAD_SESSION_EXPIRED",
        "회사 문서 업로드 시간이 만료되었습니다. 다시 시작해주세요.",
    ),
    IDEMPOTENCY_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_DOCUMENT_IDEMPOTENCY_CONFLICT",
        "같은 멱등 키로 다른 회사 문서 요청을 처리할 수 없습니다.",
    ),
    VERSION_CONFLICT(
        HttpStatus.CONFLICT,
        "COMPANY_DOCUMENT_VERSION_CONFLICT",
        "현재 회사 문서 상태에서 새 문서를 만들 수 없습니다.",
    ),
    OCR_RETRY_EXPIRED(
        HttpStatus.CONFLICT,
        "COMPANY_DOCUMENT_OCR_RETRY_EXPIRED",
        "같은 파일로 다시 처리할 수 있는 시간이 지났습니다. 새 파일을 업로드해주세요.",
    ),
    BUSINESS_VERIFICATION_RETRY_EXPIRED(
        HttpStatus.CONFLICT,
        "BUSINESS_VERIFICATION_RETRY_EXPIRED",
        "같은 판독 결과로 사업자 확인을 다시 처리할 수 있는 시간이 지났습니다. 새 파일을 업로드해주세요.",
    ),
    UPLOAD_INTEGRITY_FAILED(
        HttpStatus.UNPROCESSABLE_ENTITY,
        "COMPANY_DOCUMENT_UPLOAD_INTEGRITY_FAILED",
        "업로드한 회사 문서를 확인할 수 없습니다. 다시 업로드해주세요.",
    ),
    STORAGE_UNAVAILABLE(
        HttpStatus.SERVICE_UNAVAILABLE,
        "COMPANY_DOCUMENT_STORAGE_UNAVAILABLE",
        "회사 문서 업로드 저장소를 사용할 수 없습니다.",
    ),
}
