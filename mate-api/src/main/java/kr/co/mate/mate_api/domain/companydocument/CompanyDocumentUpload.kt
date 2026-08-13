package kr.co.mate.mate_api.domain.companydocument

import kr.co.mate.mate_api.global.exception.CompanyDocumentErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.text.Normalizer
import java.time.Duration
import java.util.Locale

/** 현재 지원하는 회사 문서 종류이며 최초 업로드는 사업자등록증만 허용한다. */
enum class CompanyDocumentType {
    BUSINESS_REGISTRATION,
}

/** 회사 문서 version의 direct upload 검증 및 OCR 대기 상태다. */
enum class CompanyDocumentVersionStatus {
    UPLOAD_READY,
    OCR_PENDING,
    OCR_PROCESSING,
    OCR_RETRY_WAIT,
    OCR_FAILED,
    REUPLOAD_REQUIRED,
    OCR_SUCCEEDED,
    VERIFICATION_PENDING,
    VERIFICATION_FAILED,
    VERIFICATION_REJECTED,
    COMPANY_CONFIRMATION_REQUIRED,
    VERIFIED,
    REPLACED,
    DELETED,
    PURGED,
}

/** HEAD로 확인한 private object의 서버 측 암호화 방식이다. */
enum class CompanyDocumentStorageEncryption {
    NONE,
    AES256,
}

/** 사용자에게 발급하는 비공개 원본 접근 티켓의 표시 목적이다. */
enum class CompanyDocumentAccessPurpose {
    PREVIEW,
    DOWNLOAD,
}

/** 업로드 거절 시 DB와 운영 지표에만 남기는 비민감 실패 분류다. */
enum class CompanyDocumentUploadFailureCode {
    UPLOAD_INTEGRITY_MISMATCH,
}

/** 브라우저 PUT URL과 서버 upload session의 고정 보안 수명주기다. */
object CompanyDocumentUploadPolicy {
    val MIN_PRESIGN_DURATION: Duration = Duration.ofSeconds(1)
    val PRESIGN_DURATION: Duration = Duration.ofMinutes(10)
    val OCR_DOWNLOAD_DURATION: Duration = Duration.ofMinutes(2)
    val USER_DOWNLOAD_DURATION: Duration = Duration.ofMinutes(2)
    val SESSION_DURATION: Duration = Duration.ofMinutes(30)
}

/** 검증·정규화가 끝난 최초 회사 문서 업로드 metadata다. */
data class CompanyDocumentUpload(
    val documentType: CompanyDocumentType,
    val originalFilename: String,
    val contentType: String,
    val sizeBytes: Long,
    val sha256: String,
) {
    companion object {
        const val MAX_SIZE_BYTES: Long = 10L * 1024L * 1024L
        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
        private val CONTROL_OR_PATH_PATTERN = Regex("[\\p{Cc}\\p{Cf}/\\\\]")
        private val ALLOWED_FORMATS =
            mapOf(
                "pdf" to "application/pdf",
                "jpg" to "image/jpeg",
                "jpeg" to "image/jpeg",
                "png" to "image/png",
            )

        /** 요청값을 저장·멱등 비교에 사용할 단일 형태로 정규화하고 형식·크기·checksum을 검증한다. */
        fun of(
            documentType: String,
            originalFilename: String,
            contentType: String,
            sizeBytes: Long,
            sha256: String,
        ): CompanyDocumentUpload {
            if (documentType != CompanyDocumentType.BUSINESS_REGISTRATION.name) {
                throw MateException(CompanyDocumentErrorCode.TYPE_NOT_ALLOWED)
            }
            val normalizedFilename = Normalizer.normalize(originalFilename.trim(), Normalizer.Form.NFC)
            if (
                normalizedFilename.isEmpty() ||
                normalizedFilename.length > 255 ||
                CONTROL_OR_PATH_PATTERN.containsMatchIn(normalizedFilename)
            ) {
                throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
            val extension = normalizedFilename.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ALLOWED_FORMATS[extension] != contentType) {
                throw MateException(CompanyDocumentErrorCode.TYPE_NOT_ALLOWED)
            }
            if (sizeBytes > MAX_SIZE_BYTES) {
                throw MateException(CompanyDocumentErrorCode.TOO_LARGE)
            }
            if (sizeBytes < 1L || !SHA256_PATTERN.matches(sha256)) {
                throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
            return CompanyDocumentUpload(
                CompanyDocumentType.BUSINESS_REGISTRATION,
                normalizedFilename,
                contentType,
                sizeBytes,
                sha256,
            )
        }
    }

    /** 민감한 파일명과 전체 checksum을 예외·로그 문자열에 노출하지 않는다. */
    override fun toString(): String =
        "CompanyDocumentUpload(documentType=$documentType, contentType=$contentType, sizeBytes=$sizeBytes, metadata=[REDACTED])"
}
