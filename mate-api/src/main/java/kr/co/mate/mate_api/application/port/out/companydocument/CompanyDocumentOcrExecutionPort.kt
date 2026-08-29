package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import java.math.BigDecimal
import java.time.LocalDate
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

/** Mate AI 응답을 검증한 뒤 Backend가 처리할 수 있게 나눈 성공 결과와 실패 이유다. */
sealed interface CompanyDocumentOcrExecutionOutcome {
    /** 공식 사업자등록증명에서 사업자번호·회사명·대표자명·개업일·사업장 주소·발급일을 모두 확인한 결과다. */
    class Succeeded(
        val identity: CompanyDocumentOcrExecutionIdentity,
        val detectedContentType: String,
        val pageCount: Int,
        val engine: String,
        val engineVersion: String,
        val modelVersion: String,
        val detectedDocumentKind: CompanyDocumentOcrDetectedDocumentKind,
        val documentKindConfidence: BigDecimal,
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

/** 성공한 사업자등록증명에서 형식 검증을 마친 필수 여섯 필드다. */
class CompanyDocumentOcrFields(
    val businessNumber: CompanyDocumentOcrField,
    val companyName: CompanyDocumentOcrTextField,
    val representativeName: CompanyDocumentOcrField,
    val openingDate: CompanyDocumentOcrField,
    val businessAddress: CompanyDocumentOcrTextField,
    val issueDate: CompanyDocumentOcrDateField,
) {
    override fun toString(): String = "CompanyDocumentOcrFields([REDACTED])"
}

/** 외부 응답에서 형식 검증을 마친 문자열 필드와 신뢰도다. */
class CompanyDocumentOcrField(
    val value: String,
    val confidence: BigDecimal,
) {
    override fun toString(): String = "CompanyDocumentOcrField(confidence=$confidence, value=[REDACTED])"
}

/** 외부 응답의 문구와 Backend가 비교·저장에 사용할 정규화값, 신뢰도와 판독 출처다. */
class CompanyDocumentOcrTextField(
    val rawValue: String,
    val normalizedValue: String,
    val confidence: BigDecimal,
    val provenance: CompanyDocumentOcrFieldProvenance,
) {
    override fun toString(): String = "CompanyDocumentOcrTextField(confidence=$confidence, provenance=$provenance, value=[REDACTED])"
}

/** 회사명과 사업장 주소가 사업자등록증명 OCR에서 나온 값임을 영속 경계까지 전달한다. */
enum class CompanyDocumentOcrFieldProvenance {
    BUSINESS_REGISTRATION_CERTIFICATE_OCR,
}

/** 외부 응답에서 형식 검증을 마친 발급일과 신뢰도다. */
class CompanyDocumentOcrDateField(
    val value: LocalDate,
    val confidence: BigDecimal,
) {
    override fun toString(): String = "CompanyDocumentOcrDateField(confidence=$confidence, value=[REDACTED])"
}

/** OCR이 판독한 실제 문서 종류다. */
enum class CompanyDocumentOcrDetectedDocumentKind {
    BUSINESS_REGISTRATION_CERTIFICATE,
    BUSINESS_REGISTRATION_CARD,
    OTHER_DOCUMENT,
    UNDETERMINED,
}

/** Mate AI가 보낸 세부 표현을 제거하고 Backend가 처리할 실패 이유만 남긴다. */
enum class CompanyDocumentOcrFailureCategory {
    UNREADABLE,
    DOCUMENT_TYPE_UNDETERMINED,
    DOCUMENT_TYPE_MISMATCH,
    REQUIRED_FIELD_MISSING,
    INVALID_FIELD_FORMAT,
    ISSUE_DATE_UNAVAILABLE,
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
