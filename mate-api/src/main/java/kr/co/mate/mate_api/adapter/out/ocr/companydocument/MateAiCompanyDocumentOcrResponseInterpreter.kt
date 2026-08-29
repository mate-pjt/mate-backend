package kr.co.mate.mate_api.adapter.out.ocr.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDateField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrDetectedDocumentKind
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionIdentity
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFieldProvenance
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFields
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrTextField
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.util.RawValue
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.HexFormat
import java.util.TreeMap
import java.util.UUID

/** Mate AI 응답이 현재 요청과 일치하고 값이 바뀌지 않았는지 확인해 Backend가 사용할 결과로 바꾼다. */
@Component
class MateAiCompanyDocumentOcrResponseInterpreter(
    private val objectMapper: ObjectMapper,
) {
    internal fun interpret(
        response: Response,
        command: CompanyDocumentOcrExecutionCommand,
    ): CompanyDocumentOcrExecutionOutcome {
        // 먼저 작업 번호와 파일 정보가 요청한 문서를 가리키는지 확인한다.
        val executionIdentity = response.validatedRequestMatch(command)

        // 성공과 실패가 각각 요구하는 값을 확인하고 처리 서비스가 이해하는 결과로 바꾼다.
        return when (response.status) {
            STATUS_SUCCEEDED -> response.toSuccess(executionIdentity)
            STATUS_FAILED -> response.toFailure(executionIdentity)
            else -> invalidResponse()
        }
    }

    /** 응답의 작업 번호와 파일 정보가 보낸 요청과 같은지 확인한다. */
    private fun Response.validatedRequestMatch(command: CompanyDocumentOcrExecutionCommand): CompanyDocumentOcrExecutionIdentity {
        if (
            ocrJobId != command.ocrJobId ||
            documentId != command.documentId ||
            versionId != command.versionId ||
            !MessageDigest.isEqual(
                sha256.toByteArray(StandardCharsets.US_ASCII),
                command.sha256.toByteArray(StandardCharsets.US_ASCII),
            )
        ) {
            invalidResponse()
        }
        return CompanyDocumentOcrExecutionIdentity(ocrJobId, documentId, versionId, sha256)
    }

    /** 성공 응답의 문서 종류와 여섯 필드가 중간에 바뀌지 않았는지 확인해 처리 가능한 결과로 바꾼다. */
    private fun Response.toSuccess(executionIdentity: CompanyDocumentOcrExecutionIdentity): CompanyDocumentOcrExecutionOutcome.Succeeded {
        if (failureCategory != null || retryable || pageCount != 1 || durationMs == null || durationMs < 0) invalidResponse()
        val actualContentType = detectedContentType?.takeIf(ALLOWED_CONTENT_TYPES::contains) ?: invalidResponse()
        val actualEngine = engine?.takeIf { it.isNotBlank() && it.length <= 80 } ?: invalidResponse()
        val actualEngineVersion = engineVersion?.takeIf { it.isNotBlank() && it.length <= 80 } ?: invalidResponse()
        val actualModelVersion = modelVersion?.takeIf { it.isNotBlank() && it.length <= 120 } ?: invalidResponse()
        val actualDocumentKind = detectedDocumentKind.toDetectedDocumentKind()
        if (actualDocumentKind != CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE) invalidResponse()
        val actualDocumentKindConfidence = documentKindConfidence.validatedConfidence()
        val digest = resultDigest?.takeIf(HEX_SHA256::matches) ?: invalidResponse()
        val actualFields = fields?.validated() ?: invalidResponse()

        // 받은 필드로 결과 확인값을 다시 계산해 응답 내용이 바뀌지 않았는지 확인한다.
        if (!MessageDigest.isEqual(digest.toByteArray(), recalculatedResultDigest().toByteArray())) invalidResponse()
        return CompanyDocumentOcrExecutionOutcome.Succeeded(
            identity = executionIdentity,
            detectedContentType = actualContentType,
            pageCount = pageCount,
            engine = actualEngine,
            engineVersion = actualEngineVersion,
            modelVersion = actualModelVersion,
            detectedDocumentKind = actualDocumentKind,
            documentKindConfidence = actualDocumentKindConfidence,
            durationMs = durationMs,
            resultDigest = digest,
            fields =
                CompanyDocumentOcrFields(
                    businessNumber = actualFields.businessNumber.toExtractedField(BUSINESS_NUMBER),
                    companyName = actualFields.companyName.toCertificateTextField(COMPANY_NAME_MAX_LENGTH),
                    representativeName = actualFields.representativeName.toRepresentativeNameField(),
                    openingDate = actualFields.openingDate.toExtractedField(OPENING_DATE),
                    businessAddress = actualFields.businessAddress.toCertificateTextField(BUSINESS_ADDRESS_MAX_LENGTH),
                    issueDate = actualFields.issueDate.toIssueDateField(),
                ),
        )
    }

    /** 실패 응답의 값 조합을 확인하고 부분 판독값은 저장하지 않은 채 실패 이유만 남긴다. */
    private fun Response.toFailure(executionIdentity: CompanyDocumentOcrExecutionIdentity): CompanyDocumentOcrExecutionOutcome.Failed {
        val category =
            runCatching { ResponseFailureCategory.valueOf(failureCategory ?: "") }
                .getOrElse { invalidResponse() }
        if (retryable != category.retryable) invalidResponse()

        // 판독 결과가 있는 실패와 AI 실행 전에 끝난 실패를 서로 다른 값 조합으로 확인한다.
        val applicationCategory =
            when {
                category == ResponseFailureCategory.UNREADABLE && !hasAnyContentResult() -> {
                    validateOperationalFailure()
                    CompanyDocumentOcrFailureCategory.UNREADABLE
                }

                category in CONTENT_FAILURES -> {
                    val actualFields = validatedContentFailure()
                    category.toContentFailure(detectedDocumentKind.toDetectedDocumentKind(), actualFields)
                }

                else -> {
                    validateOperationalFailure()
                    runCatching { CompanyDocumentOcrFailureCategory.valueOf(category.name) }
                        .getOrElse { invalidResponse() }
                }
            }
        return CompanyDocumentOcrExecutionOutcome.Failed(executionIdentity, applicationCategory, retryable)
    }

    /** 판독하지 못한 응답이 분석 전 실패인지, 일부 분석 후 실패인지 구분한다. */
    private fun Response.hasAnyContentResult(): Boolean =
        detectedContentType != null ||
            pageCount != null ||
            engine != null ||
            engineVersion != null ||
            modelVersion != null ||
            detectedDocumentKind != null ||
            documentKindConfidence != null ||
            durationMs != null ||
            resultDigest != null ||
            fields != null

    /** 문서 분석까지 끝난 실패 응답의 실행 정보와 부분 필드가 중간에 바뀌지 않았는지 확인한다. */
    private fun Response.validatedContentFailure(): ValidatedOcrFields {
        if (
            detectedContentType !in ALLOWED_CONTENT_TYPES ||
            pageCount != 1 ||
            engine.isNullOrBlank() ||
            engine.length > 80 ||
            engineVersion.isNullOrBlank() ||
            engineVersion.length > 80 ||
            modelVersion.isNullOrBlank() ||
            modelVersion.length > 120 ||
            durationMs == null ||
            durationMs < 0
        ) {
            invalidResponse()
        }
        documentKindConfidence.validatedOptionalConfidence()
        val actualFields = fields?.validated() ?: invalidResponse()
        val digest = resultDigest?.takeIf(HEX_SHA256::matches) ?: invalidResponse()

        // 실패 응답도 받은 필드로 결과 확인값을 다시 계산해 변경 여부를 확인한다.
        if (!MessageDigest.isEqual(digest.toByteArray(), recalculatedResultDigest().toByteArray())) invalidResponse()
        return actualFields
    }

    /** AI 실행 자체가 실패한 응답에는 부분 OCR 값이나 결과 확인값이 없어야 한다. */
    private fun Response.validateOperationalFailure() {
        if (
            detectedContentType != null ||
            pageCount != null ||
            engine != null ||
            engineVersion != null ||
            modelVersion != null ||
            detectedDocumentKind != null ||
            documentKindConfidence != null ||
            durationMs != null ||
            resultDigest != null ||
            fields != null
        ) {
            invalidResponse()
        }
    }

    /** 한 응답에 여러 문제가 있으면 문서 종류, 발급일, 나머지 필드 순으로 사용자에게 알릴 이유를 정한다. */
    private fun ResponseFailureCategory.toContentFailure(
        documentKind: CompanyDocumentOcrDetectedDocumentKind,
        fields: ValidatedOcrFields,
    ): CompanyDocumentOcrFailureCategory =
        when (this) {
            ResponseFailureCategory.UNREADABLE -> {
                if (documentKind != CompanyDocumentOcrDetectedDocumentKind.UNDETERMINED) invalidResponse()
                CompanyDocumentOcrFailureCategory.UNREADABLE
            }

            ResponseFailureCategory.DOCUMENT_TYPE_UNDETERMINED -> {
                if (documentKind != CompanyDocumentOcrDetectedDocumentKind.UNDETERMINED) invalidResponse()
                CompanyDocumentOcrFailureCategory.DOCUMENT_TYPE_UNDETERMINED
            }

            ResponseFailureCategory.DOCUMENT_TYPE_MISMATCH -> {
                if (
                    documentKind != CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CARD &&
                    documentKind != CompanyDocumentOcrDetectedDocumentKind.OTHER_DOCUMENT
                ) {
                    invalidResponse()
                }
                CompanyDocumentOcrFailureCategory.DOCUMENT_TYPE_MISMATCH
            }

            ResponseFailureCategory.REQUIRED_FIELD_MISSING -> {
                validateCertificateFieldFailure(documentKind, fields, FieldExtractionStatus.MISSING)
                if (fields.issueDate.status in ISSUE_DATE_UNAVAILABLE_STATUSES) {
                    CompanyDocumentOcrFailureCategory.ISSUE_DATE_UNAVAILABLE
                } else {
                    CompanyDocumentOcrFailureCategory.REQUIRED_FIELD_MISSING
                }
            }

            ResponseFailureCategory.INVALID_FIELD_FORMAT -> {
                validateCertificateFieldFailure(documentKind, fields, FieldExtractionStatus.INVALID_FORMAT)
                if (fields.issueDate.status in ISSUE_DATE_UNAVAILABLE_STATUSES) {
                    CompanyDocumentOcrFailureCategory.ISSUE_DATE_UNAVAILABLE
                } else {
                    CompanyDocumentOcrFailureCategory.INVALID_FIELD_FORMAT
                }
            }

            ResponseFailureCategory.LOW_CONFIDENCE -> {
                if (
                    documentKind != CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE ||
                    fields.all.any { it.status == FieldExtractionStatus.MISSING || it.status == FieldExtractionStatus.INVALID_FORMAT }
                ) {
                    invalidResponse()
                }
                CompanyDocumentOcrFailureCategory.LOW_CONFIDENCE
            }

            else -> invalidResponse()
        }

    /** 여러 필드에 문제가 있으면 발급일을 포함한 정해진 우선순위와 실제 상태가 맞는지 확인한다. */
    private fun validateCertificateFieldFailure(
        documentKind: CompanyDocumentOcrDetectedDocumentKind,
        fields: ValidatedOcrFields,
        expectedStatus: FieldExtractionStatus,
    ) {
        if (
            documentKind != CompanyDocumentOcrDetectedDocumentKind.BUSINESS_REGISTRATION_CERTIFICATE ||
            expectedStatus !in fields.all.map(ValidatedOcrField::status)
        ) {
            invalidResponse()
        }
        if (expectedStatus == FieldExtractionStatus.INVALID_FORMAT && fields.all.any { it.status == FieldExtractionStatus.MISSING }) {
            invalidResponse()
        }
    }

    private fun OcrFields.validated(): ValidatedOcrFields =
        ValidatedOcrFields(
            businessNumber.validated(),
            companyName.validated(),
            representativeName.validated(),
            openingDate.validated(),
            businessAddress.validated(),
            issueDate.validated(),
        )

    private fun OcrField.validated(): ValidatedOcrField {
        val actualStatus = runCatching { FieldExtractionStatus.valueOf(status) }.getOrElse { invalidResponse() }
        confidence.validatedOptionalConfidence()
        when (actualStatus) {
            FieldExtractionStatus.EXTRACTED,
            FieldExtractionStatus.LOW_CONFIDENCE,
            -> if (value == null || confidence == null) invalidResponse()

            FieldExtractionStatus.MISSING -> if (value != null || confidence != null) invalidResponse()
            FieldExtractionStatus.INVALID_FORMAT -> if (value != null) invalidResponse()
        }
        return ValidatedOcrField(value, confidence, actualStatus)
    }

    private fun ValidatedOcrField.toExtractedField(pattern: Regex): CompanyDocumentOcrField {
        if (status != FieldExtractionStatus.EXTRACTED) invalidResponse()
        val actualValue = value?.takeIf(pattern::matches) ?: invalidResponse()
        return CompanyDocumentOcrField(actualValue, confidence ?: invalidResponse())
    }

    /** 대표자명은 글자 수와 허용 문자를 확인하되 한글과 영문에만 한정하지 않는다. */
    private fun ValidatedOcrField.toRepresentativeNameField(): CompanyDocumentOcrField {
        if (status != FieldExtractionStatus.EXTRACTED) invalidResponse()
        val actualValue = value ?: invalidResponse()
        val normalized = Normalizer.normalize(actualValue, Normalizer.Form.NFC)
        if (
            actualValue != normalized ||
            normalized.codePointCount(0, normalized.length) !in 1..50 ||
            !normalized.codePoints().allMatch { codePoint ->
                Character.isLetter(codePoint) || codePoint == ' '.code || codePoint == '·'.code || codePoint == '.'.code
            }
        ) {
            invalidResponse()
        }
        return CompanyDocumentOcrField(actualValue, confidence ?: invalidResponse())
    }

    /** 회사명·사업장 주소의 wire 값을 보존하고 NFC·공백 규칙으로 비교 가능한 값을 함께 만든다. */
    private fun ValidatedOcrField.toCertificateTextField(maxLength: Int): CompanyDocumentOcrTextField {
        if (status != FieldExtractionStatus.EXTRACTED) invalidResponse()
        val rawValue = value ?: invalidResponse()
        val normalizedValue =
            NORMALIZABLE_WHITESPACE
                .replace(Normalizer.normalize(rawValue, Normalizer.Form.NFC).trim(), " ")
        if (
            rawValue.codePointCount(0, rawValue.length) !in 1..maxLength ||
            normalizedValue.codePointCount(0, normalizedValue.length) !in 1..maxLength ||
            normalizedValue.codePoints().noneMatch(Character::isLetterOrDigit) ||
            normalizedValue.codePoints().anyMatch(Character::isISOControl)
        ) {
            invalidResponse()
        }
        return CompanyDocumentOcrTextField(
            rawValue = rawValue,
            normalizedValue = normalizedValue,
            confidence = confidence ?: invalidResponse(),
            provenance = CompanyDocumentOcrFieldProvenance.BUSINESS_REGISTRATION_CERTIFICATE_OCR,
        )
    }

    private fun ValidatedOcrField.toIssueDateField(): CompanyDocumentOcrDateField {
        if (status != FieldExtractionStatus.EXTRACTED) invalidResponse()
        val actualValue =
            runCatching { LocalDate.parse(value ?: "", DateTimeFormatter.BASIC_ISO_DATE) }
                .getOrElse { invalidResponse() }
        return CompanyDocumentOcrDateField(actualValue, confidence ?: invalidResponse())
    }

    private fun String?.toDetectedDocumentKind(): CompanyDocumentOcrDetectedDocumentKind =
        runCatching { CompanyDocumentOcrDetectedDocumentKind.valueOf(this ?: "") }
            .getOrElse { invalidResponse() }

    private fun BigDecimal?.validatedConfidence(): BigDecimal =
        this?.takeIf { it >= BigDecimal.ZERO && it <= BigDecimal.ONE } ?: invalidResponse()

    private fun BigDecimal?.validatedOptionalConfidence(): BigDecimal? =
        this?.also { if (it < BigDecimal.ZERO || it > BigDecimal.ONE) invalidResponse() }

    /** Mate AI와 같은 순서로 응답 내용을 다시 계산해 중간에 값이 바뀐 응답을 거부한다. */
    private fun Response.recalculatedResultDigest(): String {
        val valuesToCheck =
            sortedMapOf<String, Any?>(
                "ocrJobId" to ocrJobId,
                "documentId" to documentId,
                "versionId" to versionId,
                "sha256" to sha256,
                "status" to status,
                "detectedContentType" to detectedContentType,
                "pageCount" to pageCount,
                "engine" to engine,
                "engineVersion" to engineVersion,
                "modelVersion" to modelVersion,
                "detectedDocumentKind" to detectedDocumentKind,
                "documentKindConfidence" to documentKindConfidence.canonicalConfidence(),
                "fields" to fields?.valuesToCheck(),
                "failureCategory" to failureCategory,
                "retryable" to retryable,
            )
        val encoded =
            try {
                objectMapper.writeValueAsBytes(valuesToCheck)
            } catch (_: RuntimeException) {
                invalidResponse()
            }
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded))
    }

    private fun OcrFields.valuesToCheck(): Map<String, Any> =
        sortedMapOf(
            "businessNumber" to businessNumber.valuesToCheck(),
            "companyName" to companyName.valuesToCheck(),
            "representativeName" to representativeName.valuesToCheck(),
            "openingDate" to openingDate.valuesToCheck(),
            "businessAddress" to businessAddress.valuesToCheck(),
            "issueDate" to issueDate.valuesToCheck(),
        )

    private fun OcrField.valuesToCheck(): Map<String, Any?> =
        TreeMap<String, Any?>().apply {
            put("value", value)
            put("confidence", confidence.canonicalConfidence())
            put("status", status)
        }

    /** Mate AI와 같은 숫자 표기를 사용해 판독 신뢰도를 결과 확인값 계산에 포함한다. */
    private fun BigDecimal?.canonicalConfidence(): RawValue? =
        this?.let { confidence ->
            val normalized = confidence.stripTrailingZeros()
            val encoded =
                when {
                    confidence.compareTo(BigDecimal.ZERO) == 0 -> "0.0"
                    confidence.compareTo(BigDecimal.ONE) == 0 -> "1.0"
                    confidence >= PYTHON_PLAIN_FLOAT_THRESHOLD -> normalized.toPlainString()
                    else -> {
                        val exponent = normalized.precision() - normalized.scale() - 1
                        val mantissa =
                            normalized
                                .movePointLeft(exponent)
                                .stripTrailingZeros()
                                .toPlainString()
                        val exponentSign = if (exponent >= 0) "+" else "-"
                        val exponentMagnitude =
                            kotlin.math
                                .abs(exponent)
                                .toString()
                                .padStart(2, '0')
                        "${mantissa}e$exponentSign$exponentMagnitude"
                    }
                }
            RawValue(encoded)
        }

    private fun invalidResponse(): Nothing =
        throw CompanyDocumentOcrExecutionException(
            CompanyDocumentOcrFailureCategory.INVALID_RESPONSE,
            retryable = false,
        )

    internal class Response(
        val ocrJobId: UUID,
        val documentId: UUID,
        val versionId: UUID,
        val sha256: String,
        val status: String,
        val detectedContentType: String?,
        val pageCount: Int?,
        val engine: String?,
        val engineVersion: String?,
        val modelVersion: String?,
        val detectedDocumentKind: String?,
        val documentKindConfidence: BigDecimal?,
        val durationMs: Long?,
        val resultDigest: String?,
        val fields: OcrFields?,
        val failureCategory: String?,
        val retryable: Boolean,
    ) {
        override fun toString(): String = "Response(request=[REDACTED], result=[REDACTED])"
    }

    internal class OcrFields(
        val businessNumber: OcrField,
        val companyName: OcrField,
        val representativeName: OcrField,
        val openingDate: OcrField,
        val businessAddress: OcrField,
        val issueDate: OcrField,
    ) {
        override fun toString(): String = "OcrFields([REDACTED])"
    }

    internal class OcrField(
        val value: String?,
        val confidence: BigDecimal?,
        val status: String,
    ) {
        override fun toString(): String = "OcrField(confidence=$confidence, value=[REDACTED])"
    }

    private class ValidatedOcrFields(
        val businessNumber: ValidatedOcrField,
        val companyName: ValidatedOcrField,
        val representativeName: ValidatedOcrField,
        val openingDate: ValidatedOcrField,
        val businessAddress: ValidatedOcrField,
        val issueDate: ValidatedOcrField,
    ) {
        val all: List<ValidatedOcrField> =
            listOf(businessNumber, companyName, representativeName, openingDate, businessAddress, issueDate)
    }

    private class ValidatedOcrField(
        val value: String?,
        val confidence: BigDecimal?,
        val status: FieldExtractionStatus,
    )

    private enum class FieldExtractionStatus {
        EXTRACTED,
        LOW_CONFIDENCE,
        MISSING,
        INVALID_FORMAT,
    }

    private enum class ResponseFailureCategory(
        val retryable: Boolean,
    ) {
        UNREADABLE(false),
        DOCUMENT_TYPE_UNDETERMINED(false),
        DOCUMENT_TYPE_MISMATCH(false),
        REQUIRED_FIELD_MISSING(false),
        INVALID_FIELD_FORMAT(false),
        LOW_CONFIDENCE(false),
        DAMAGED_FILE(false),
        UNSUPPORTED_ACTUAL_TYPE(false),
        CHECKSUM_MISMATCH(false),
        PROCESSING_TIMEOUT(true),
        ENGINE_UNAVAILABLE(true),
        INTERNAL_ERROR(true),
    }

    private companion object {
        const val STATUS_SUCCEEDED = "SUCCEEDED"
        const val STATUS_FAILED = "FAILED"
        val CONTENT_FAILURES =
            setOf(
                ResponseFailureCategory.UNREADABLE,
                ResponseFailureCategory.DOCUMENT_TYPE_UNDETERMINED,
                ResponseFailureCategory.DOCUMENT_TYPE_MISMATCH,
                ResponseFailureCategory.REQUIRED_FIELD_MISSING,
                ResponseFailureCategory.INVALID_FIELD_FORMAT,
                ResponseFailureCategory.LOW_CONFIDENCE,
            )
        val ISSUE_DATE_UNAVAILABLE_STATUSES =
            setOf(FieldExtractionStatus.MISSING, FieldExtractionStatus.INVALID_FORMAT)
        val ALLOWED_CONTENT_TYPES = setOf("application/pdf", "image/jpeg", "image/png")
        val PYTHON_PLAIN_FLOAT_THRESHOLD = BigDecimal("0.0001")
        val HEX_SHA256 = Regex("^[0-9a-f]{64}$")
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
        val OPENING_DATE = Regex("^[0-9]{8}$")
        val NORMALIZABLE_WHITESPACE = Regex("[\\p{Z}\\s]+")
        const val COMPANY_NAME_MAX_LENGTH = 200
        const val BUSINESS_ADDRESS_MAX_LENGTH = 500
    }
}
