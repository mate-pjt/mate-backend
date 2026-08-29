package kr.co.mate.mate_api.application.port.out.companydocument

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrJobIdentity
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentOcrRetryPolicy
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 문서 OCR job의 짧은 claim transaction과 fencing된 결과 전이를 제공하는 출력 포트다. */
interface CompanyDocumentOcrJobPersistencePort {
    /** due 또는 만료 lease 한 건을 잠금 대기 없이 선점하고 외부 호출에 필요한 snapshot을 반환한다. */
    fun claimNext(command: ClaimCompanyDocumentOcrJobCommand): CompanyDocumentOcrJobClaim?

    /** 현재 lease와 실행 identity가 모두 같은 일시 실패만 다음 정책 시각으로 예약한다. */
    fun scheduleRetry(command: ScheduleCompanyDocumentOcrRetryCommand): Boolean

    /** 현재 lease의 성공 결과만 한 번 적용하고 동일 digest 중복과 충돌을 구분한다. */
    fun completeSuccess(command: CompleteCompanyDocumentOcrCommand): CompanyDocumentOcrCompletionOutcome

    /** 현재 lease의 영구 실패 또는 재시도 소진 실패만 terminal 상태로 확정한다. */
    fun markFailed(command: FailCompanyDocumentOcrCommand): Boolean

    /** 네 번째 실행 중 lease가 만료된 job 한 건을 잠금 대기 없이 최종 실패로 회수한다. */
    fun failNextExhaustedLease(command: FailExhaustedCompanyDocumentOcrLeaseCommand): Boolean
}

/** OCR worker가 새 lease를 받을 시각과 매 claim마다 달라지는 fencing owner다. */
data class ClaimCompanyDocumentOcrJobCommand(
    val leaseOwner: UUID,
    val claimedAt: OffsetDateTime,
    val leaseUntil: OffsetDateTime,
) {
    init {
        require(leaseUntil.isAfter(claimedAt)) { "OCR lease must expire after claim" }
    }
}

/** DB transaction이 끝난 뒤 presigned URL 생성과 HTTP 호출에 사용하는 불변 claim snapshot이다. */
class CompanyDocumentOcrJobClaim(
    val identity: CompanyDocumentOcrJobIdentity,
    val documentId: UUID,
    val documentType: CompanyDocumentType,
    val processingGeneration: Int,
    val attemptCount: Int,
    val leaseOwner: UUID,
    val leaseUntil: OffsetDateTime,
    val contentType: String,
    val sizeBytes: Long,
    val expectedBusinessNumber: String?,
    val storageLocation: CompanyDocumentStorageLocation,
    val storageVersionId: CompanyDocumentStorageVersionId,
) {
    /** checksum, 회사 사업자번호와 비공개 object 위치·version을 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "CompanyDocumentOcrJobClaim(identity=$identity, documentId=$documentId, documentType=$documentType, " +
            "processingGeneration=$processingGeneration, attemptCount=$attemptCount, leaseOwner=$leaseOwner, " +
            "leaseUntil=$leaseUntil, contentType=$contentType, businessIdentityAndStorage=[REDACTED])"
}

/** 일시 실패를 현재 실행권 기준으로 5·10·15초 정책에 맞춰 예약하는 CAS 입력이다. */
data class ScheduleCompanyDocumentOcrRetryCommand(
    val identity: CompanyDocumentOcrJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failureCategory: CompanyDocumentOcrFailureCategory,
    val failedAt: OffsetDateTime,
    val nextAttemptAt: OffsetDateTime,
) {
    init {
        require(failureCategory.retryable) { "Permanent OCR failure cannot be retried" }
        require(attemptCount in 1 until CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS) {
            "Exhausted OCR job cannot be retried"
        }
        require(CompanyDocumentOcrRetryPolicy.nextAttemptAt(attemptCount, failedAt)?.isEqual(nextAttemptAt) == true) {
            "OCR retry time does not match policy"
        }
    }
}

/** OCR가 추출한 한 필드의 정규화 값과 confidence이며 진단 출력은 값을 숨긴다. */
class CompanyDocumentOcrExtractedField(
    val normalizedValue: String,
    val confidence: BigDecimal,
) {
    init {
        require(normalizedValue.isNotBlank()) { "OCR normalized field must not be blank" }
        require(confidence >= BigDecimal.ZERO && confidence <= BigDecimal.ONE) { "OCR confidence must be between 0 and 1" }
    }

    override fun toString(): String = "CompanyDocumentOcrExtractedField(confidence=$confidence, value=[REDACTED])"
}

/** 증명서에서 읽은 원문과 정규화값을 동일 confidence·출처에 묶어 저장 경계로 전달한다. */
class CompanyDocumentOcrExtractedTextField(
    val rawValue: String,
    val normalizedValue: String,
    val confidence: BigDecimal,
    val provenance: CompanyDocumentOcrFieldProvenance,
) {
    init {
        require(rawValue.isNotBlank()) { "OCR raw text field must not be blank" }
        require(normalizedValue.isNotBlank()) { "OCR normalized text field must not be blank" }
        require(confidence >= BigDecimal.ZERO && confidence <= BigDecimal.ONE) { "OCR confidence must be between 0 and 1" }
    }

    override fun toString(): String =
        "CompanyDocumentOcrExtractedTextField(confidence=$confidence, provenance=$provenance, value=[REDACTED])"
}

/** 사업자등록증명의 발급일과 판독 신뢰도이며 로그에는 날짜를 숨긴다. */
class CompanyDocumentOcrExtractedDate(
    val value: LocalDate,
    val confidence: BigDecimal,
) {
    init {
        require(confidence >= BigDecimal.ZERO && confidence <= BigDecimal.ONE) { "OCR confidence must be between 0 and 1" }
    }

    override fun toString(): String = "CompanyDocumentOcrExtractedDate(confidence=$confidence, value=[REDACTED])"
}

/** 공식 문서 여부와 여섯 필드, AI 실행 정보를 묶은 결과이며 로그에 민감 원문을 포함하지 않는다. */
class BusinessRegistrationOcrResult(
    val detectedDocumentKind: CompanyDocumentOcrDetectedDocumentKind,
    val documentKindConfidence: BigDecimal,
    val businessNumber: CompanyDocumentOcrExtractedField,
    val companyName: CompanyDocumentOcrExtractedTextField,
    val representativeName: CompanyDocumentOcrExtractedField,
    val openingDate: CompanyDocumentOcrExtractedField,
    val businessAddress: CompanyDocumentOcrExtractedTextField,
    val issueDate: CompanyDocumentOcrExtractedDate,
    val detectedContentType: String,
    val pageCount: Int,
    val engine: String,
    val engineVersion: String,
    val modelVersion: String,
    val durationMs: Long,
    val resultDigest: String,
    val extractedAt: OffsetDateTime,
) {
    init {
        require(detectedDocumentKind == CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE) {
            "Successful OCR result must be a business registration certificate"
        }
        require(documentKindConfidence >= BigDecimal.ZERO && documentKindConfidence <= BigDecimal.ONE) {
            "OCR document kind confidence must be between 0 and 1"
        }
        require(BUSINESS_NUMBER_PATTERN.matches(businessNumber.normalizedValue)) {
            "Business number must contain ten digits"
        }
        require(representativeName.normalizedValue.length <= 100) { "Representative name is too long" }
        require(companyName.rawValue.length <= 200 && companyName.normalizedValue.length <= 200) {
            "Company name is too long"
        }
        require(businessAddress.rawValue.length <= 500 && businessAddress.normalizedValue.length <= 500) {
            "Business address is too long"
        }
        require(OPENING_DATE_PATTERN.matches(openingDate.normalizedValue)) { "Opening date must use yyyyMMdd" }
        require(detectedContentType in ALLOWED_CONTENT_TYPES) { "Unsupported detected OCR content type" }
        require(pageCount == 1) { "Business registration OCR requires exactly one page" }
        require(engine.isNotBlank() && engineVersion.isNotBlank() && modelVersion.isNotBlank()) {
            "OCR model metadata must not be blank"
        }
        require(durationMs >= 0L) { "OCR duration must not be negative" }
        require(SHA256_PATTERN.matches(resultDigest)) { "OCR result digest must be lowercase SHA-256" }
    }

    /** 개인정보와 결과 확인값을 로그 문자열에서 숨긴다. */
    override fun toString(): String =
        "BusinessRegistrationOcrResult(detectedDocumentKind=$detectedDocumentKind, " +
            "documentKindConfidence=$documentKindConfidence, detectedContentType=$detectedContentType, pageCount=$pageCount, " +
            "engine=$engine, engineVersion=$engineVersion, modelVersion=$modelVersion, " +
            "durationMs=$durationMs, extractedAt=$extractedAt, fieldsAndDigest=[REDACTED])"

    private companion object {
        val ALLOWED_CONTENT_TYPES = setOf("application/pdf", "image/jpeg", "image/png")
        val BUSINESS_NUMBER_PATTERN = Regex("^[0-9]{10}$")
        val OPENING_DATE_PATTERN = Regex("^[0-9]{8}$")
        val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
    }
}

/** 현재 lease의 성공 결과를 job·version·결과 행에 원자적으로 반영하는 CAS 입력이다. */
class CompleteCompanyDocumentOcrCommand(
    val identity: CompanyDocumentOcrJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val resultId: UUID,
    val verificationJobId: UUID,
    val managedPromotionId: UUID,
    val result: BusinessRegistrationOcrResult,
    val managedObject: ManagedCompanyDocumentObject,
    val completedAt: OffsetDateTime,
) {
    init {
        require(attemptCount in 1..CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS) { "Invalid OCR completion attempt" }
        require(!result.extractedAt.isAfter(completedAt)) { "OCR extraction cannot finish after completion" }
    }

    override fun toString(): String =
        "CompleteCompanyDocumentOcrCommand(identity=$identity, leaseOwner=$leaseOwner, " +
            "attemptCount=$attemptCount, resultId=$resultId, managedPromotionId=$managedPromotionId, " +
            "completedAt=$completedAt, resultAndStorage=[REDACTED])"
}

/** 성공 적용 여부를 동일 digest 중복과 stale·충돌 응답으로 나눈다. */
enum class CompanyDocumentOcrCompletionOutcome {
    APPLIED,
    ALREADY_APPLIED,
    REJECTED,
}

/** 재시도할 수 없는 실패나 네 번째 일시 실패를 terminal 상태로 저장하는 CAS 입력이다. */
data class FailCompanyDocumentOcrCommand(
    val identity: CompanyDocumentOcrJobIdentity,
    val leaseOwner: UUID,
    val attemptCount: Int,
    val failureCategory: CompanyDocumentOcrFailureCategory,
    val failedAt: OffsetDateTime,
) {
    init {
        require(attemptCount in 1..CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS) { "Invalid OCR failure attempt" }
        require(!failureCategory.retryable || attemptCount == CompanyDocumentOcrRetryPolicy.MAX_ATTEMPTS) {
            "Retryable OCR failure must use the remaining retry budget"
        }
    }
}

/** worker가 사라진 네 번째 실행을 lease 만료 시각 기준으로 최종 실패 처리하는 명령이다. */
data class FailExhaustedCompanyDocumentOcrLeaseCommand(
    val failedAt: OffsetDateTime,
)
