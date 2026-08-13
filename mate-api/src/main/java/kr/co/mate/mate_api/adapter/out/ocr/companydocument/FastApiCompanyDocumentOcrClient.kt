package kr.co.mate.mate_api.adapter.out.ocr.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionIdentity
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionPort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrField
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFields
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.HexFormat
import java.util.TreeMap
import java.util.UUID

/** presigned URL·token을 로그에 노출하지 않고 내부 FastAPI 계약을 엄격히 검증한다. */
@Component
class FastApiCompanyDocumentOcrClient(
    @param:Qualifier("companyDocumentOcrRestClient")
    private val restClient: RestClient,
    private val properties: CompanyDocumentOcrProperties,
    private val objectMapper: ObjectMapper,
) : CompanyDocumentOcrExecutionPort {
    override fun execute(command: CompanyDocumentOcrExecutionCommand): CompanyDocumentOcrExecutionOutcome {
        val response =
            try {
                restClient
                    .post()
                    .uri("/internal/v1/ocr-jobs/{ocrJobId}/executions", command.ocrJobId)
                    .header(INTERNAL_TOKEN_HEADER, properties.internalToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(OcrRequest.from(command))
                    .retrieve()
                    .body(OcrResponse::class.java)
                    ?: invalidResponse()
            } catch (exception: ResourceAccessException) {
                throw CompanyDocumentOcrExecutionException(
                    CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE,
                    retryable = true,
                )
            } catch (exception: RestClientResponseException) {
                val retryable = exception.statusCode.value() in RETRYABLE_HTTP_STATUSES || exception.statusCode.is5xxServerError
                throw CompanyDocumentOcrExecutionException(
                    if (retryable) {
                        CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE
                    } else {
                        CompanyDocumentOcrFailureCategory.INVALID_RESPONSE
                    },
                    retryable,
                )
            } catch (exception: CompanyDocumentOcrExecutionException) {
                throw exception
            } catch (exception: RuntimeException) {
                throw CompanyDocumentOcrExecutionException(
                    CompanyDocumentOcrFailureCategory.INVALID_RESPONSE,
                    retryable = false,
                )
            }
        val identity = response.validatedIdentity(command)
        return when (response.status) {
            STATUS_SUCCEEDED -> response.toSuccess(identity)
            STATUS_FAILED -> response.toFailure(identity)
            else -> invalidResponse()
        }
    }

    private fun OcrResponse.validatedIdentity(command: CompanyDocumentOcrExecutionCommand): CompanyDocumentOcrExecutionIdentity {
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

    private fun OcrResponse.toSuccess(identity: CompanyDocumentOcrExecutionIdentity): CompanyDocumentOcrExecutionOutcome.Succeeded {
        if (failureCategory != null || retryable || pageCount != 1 || durationMs == null || durationMs < 0) invalidResponse()
        val actualContentType = detectedContentType?.takeIf(ALLOWED_CONTENT_TYPES::contains) ?: invalidResponse()
        val actualEngine = engine?.takeIf { it.isNotBlank() && it.length <= 80 } ?: invalidResponse()
        val actualEngineVersion = engineVersion?.takeIf { it.isNotBlank() && it.length <= 80 } ?: invalidResponse()
        val actualModelVersion = modelVersion?.takeIf { it.isNotBlank() && it.length <= 120 } ?: invalidResponse()
        val digest = resultDigest?.takeIf(HEX_SHA256::matches) ?: invalidResponse()
        val actualFields = fields ?: invalidResponse()
        if (!MessageDigest.isEqual(digest.toByteArray(), canonicalResultDigest().toByteArray())) invalidResponse()
        return CompanyDocumentOcrExecutionOutcome.Succeeded(
            identity = identity,
            detectedContentType = actualContentType,
            pageCount = pageCount,
            engine = actualEngine,
            engineVersion = actualEngineVersion,
            modelVersion = actualModelVersion,
            durationMs = durationMs,
            resultDigest = digest,
            fields =
                CompanyDocumentOcrFields(
                    businessNumber = actualFields.businessNumber.validated(BUSINESS_NUMBER),
                    representativeName = actualFields.representativeName.validated(REPRESENTATIVE_NAME),
                    openingDate = actualFields.openingDate.validated(OPENING_DATE),
                ),
        )
    }

    private fun OcrResponse.toFailure(identity: CompanyDocumentOcrExecutionIdentity): CompanyDocumentOcrExecutionOutcome.Failed {
        if (
            detectedContentType != null ||
            pageCount != null ||
            engine != null ||
            engineVersion != null ||
            modelVersion != null ||
            durationMs != null ||
            resultDigest != null ||
            fields != null
        ) {
            invalidResponse()
        }
        val category =
            runCatching { CompanyDocumentOcrFailureCategory.valueOf(failureCategory ?: "") }
                .getOrElse { invalidResponse() }
        val expectedRetryable = category in RETRYABLE_FAILURES
        if (retryable != expectedRetryable) invalidResponse()
        return CompanyDocumentOcrExecutionOutcome.Failed(identity, category, retryable)
    }

    private fun OcrField.validated(pattern: Regex): CompanyDocumentOcrField {
        if (!pattern.matches(value) || confidence < BigDecimal.ZERO || confidence > BigDecimal.ONE) invalidResponse()
        return CompanyDocumentOcrField(value, confidence)
    }

    /** FastAPI와 같은 정렬 JSON 계약으로 응답 필드를 다시 hash해 임의 digest를 거부한다. */
    private fun OcrResponse.canonicalResultDigest(): String {
        val canonical =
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
                "fields" to fields?.canonicalMap(),
                "failureCategory" to failureCategory,
                "retryable" to retryable,
            )
        val encoded = objectMapper.writeValueAsBytes(canonical)
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(encoded))
    }

    private fun OcrFields.canonicalMap(): Map<String, Any> =
        sortedMapOf(
            "businessNumber" to businessNumber.canonicalMap(),
            "representativeName" to representativeName.canonicalMap(),
            "openingDate" to openingDate.canonicalMap(),
        )

    private fun OcrField.canonicalMap(): Map<String, Any> =
        TreeMap<String, Any>().apply {
            put("value", value)
            put("confidence", confidence)
        }

    private fun invalidResponse(): Nothing =
        throw CompanyDocumentOcrExecutionException(
            CompanyDocumentOcrFailureCategory.INVALID_RESPONSE,
            retryable = false,
        )

    private class OcrRequest(
        val ocrJobId: UUID,
        val documentId: UUID,
        val versionId: UUID,
        val attempt: Int,
        val documentType: String,
        val downloadUrl: String,
        val sha256: String,
        val contentType: String,
    ) {
        override fun toString(): String = "OcrRequest(identity=[REDACTED], source=[REDACTED])"

        companion object {
            fun from(command: CompanyDocumentOcrExecutionCommand): OcrRequest =
                OcrRequest(
                    command.ocrJobId,
                    command.documentId,
                    command.versionId,
                    command.attempt,
                    command.documentType.name,
                    command.downloadUrl,
                    command.sha256,
                    command.contentType,
                )
        }
    }

    private class OcrResponse(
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
        val durationMs: Long?,
        val resultDigest: String?,
        val fields: OcrFields?,
        val failureCategory: String?,
        val retryable: Boolean,
    ) {
        override fun toString(): String = "OcrResponse(identity=[REDACTED], result=[REDACTED])"
    }

    private class OcrFields(
        val businessNumber: OcrField,
        val representativeName: OcrField,
        val openingDate: OcrField,
    ) {
        override fun toString(): String = "OcrFields([REDACTED])"
    }

    private class OcrField(
        val value: String,
        val confidence: BigDecimal,
    ) {
        override fun toString(): String = "OcrField(confidence=$confidence, value=[REDACTED])"
    }

    private companion object {
        const val INTERNAL_TOKEN_HEADER = "X-Mate-Internal-Token"
        const val STATUS_SUCCEEDED = "SUCCEEDED"
        const val STATUS_FAILED = "FAILED"
        val RETRYABLE_HTTP_STATUSES = setOf(408, 429)
        val RETRYABLE_FAILURES =
            setOf(
                CompanyDocumentOcrFailureCategory.PROCESSING_TIMEOUT,
                CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE,
                CompanyDocumentOcrFailureCategory.INTERNAL_ERROR,
            )
        val ALLOWED_CONTENT_TYPES = setOf("application/pdf", "image/jpeg", "image/png")
        val HEX_SHA256 = Regex("^[0-9a-f]{64}$")
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
        val REPRESENTATIVE_NAME = Regex("^[가-힣A-Za-z][가-힣A-Za-z .·]{0,99}$")
        val OPENING_DATE = Regex("^[0-9]{8}$")
    }
}
