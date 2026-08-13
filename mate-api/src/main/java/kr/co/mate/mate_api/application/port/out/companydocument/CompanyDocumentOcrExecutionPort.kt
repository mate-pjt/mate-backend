package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import java.util.UUID

/** 무상태 OCR 서비스의 동기 실행 계약이다. */
fun interface CompanyDocumentOcrExecutionPort {
    fun execute(command: CompanyDocumentOcrExecutionCommand): CompanyDocumentOcrExecutionOutcome
}

/** URL·checksum을 포함하므로 문자열 표현 전체를 숨기는 OCR 호출 입력이다. */
class CompanyDocumentOcrExecutionCommand(
    val ocrJobId: UUID,
    val documentId: UUID,
    val versionId: UUID,
    val attempt: Int,
    val documentType: CompanyDocumentType,
    val downloadUrl: String,
    val sha256: String,
    val contentType: String,
) {
    override fun toString(): String =
        "CompanyDocumentOcrExecutionCommand(ocrJobId=$ocrJobId, documentId=$documentId, versionId=$versionId, " +
            "attempt=$attempt, documentType=$documentType, sensitive=[REDACTED])"
}

sealed interface CompanyDocumentOcrExecutionOutcome {
    class Succeeded(
        val identity: CompanyDocumentOcrExecutionIdentity,
        val detectedContentType: String,
        val pageCount: Int,
        val engine: String,
        val engineVersion: String,
        val modelVersion: String,
        val durationMs: Long,
        val resultDigest: String,
        val fields: CompanyDocumentOcrFields,
    ) : CompanyDocumentOcrExecutionOutcome {
        override fun toString(): String =
            "CompanyDocumentOcrExecutionOutcome.Succeeded(identity=$identity, detectedContentType=$detectedContentType, " +
                "pageCount=$pageCount, engine=$engine, modelVersion=$modelVersion, durationMs=$durationMs, result=[REDACTED])"
    }

    data class Failed(
        val identity: CompanyDocumentOcrExecutionIdentity,
        val category: CompanyDocumentOcrFailureCategory,
        val retryable: Boolean,
    ) : CompanyDocumentOcrExecutionOutcome
}

/** 응답을 job/version/checksum에 묶는 identity며 checksum은 문자열 표현에서 숨긴다. */
class CompanyDocumentOcrExecutionIdentity(
    val ocrJobId: UUID,
    val documentId: UUID,
    val versionId: UUID,
    val sha256: String,
) {
    override fun toString(): String =
        "CompanyDocumentOcrExecutionIdentity(ocrJobId=$ocrJobId, documentId=$documentId, versionId=$versionId, sha256=[REDACTED])"
}

class CompanyDocumentOcrFields(
    val businessNumber: CompanyDocumentOcrField,
    val representativeName: CompanyDocumentOcrField,
    val openingDate: CompanyDocumentOcrField,
) {
    override fun toString(): String = "CompanyDocumentOcrFields([REDACTED])"
}

class CompanyDocumentOcrField(
    val value: String,
    val confidence: java.math.BigDecimal,
) {
    override fun toString(): String = "CompanyDocumentOcrField(confidence=$confidence, value=[REDACTED])"
}

enum class CompanyDocumentOcrFailureCategory {
    UNREADABLE,
    REQUIRED_FIELD_MISSING,
    LOW_CONFIDENCE,
    DAMAGED_FILE,
    UNSUPPORTED_ACTUAL_TYPE,
    CHECKSUM_MISMATCH,
    PROCESSING_TIMEOUT,
    ENGINE_UNAVAILABLE,
    INTERNAL_ERROR,
    UPSTREAM_UNAVAILABLE,
    INVALID_RESPONSE,
}

/** 전송 또는 계약 자체가 실패했을 때 안전한 category만 worker에 전달한다. */
class CompanyDocumentOcrExecutionException(
    val category: CompanyDocumentOcrFailureCategory,
    val retryable: Boolean,
    cause: Throwable? = null,
) : RuntimeException("회사 문서 OCR 실행에 실패했습니다. category=$category", cause)
