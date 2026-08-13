package kr.co.mate.mate_api.adapter.out.http.nts

import kr.co.mate.mate_api.adapter.out.http.businessverification.BoundedOfficialApiJsonReader
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNtsProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.OffsetDateTime

/** request/response 원문과 service key를 로그·예외에 포함하지 않는 국세청 HTTP adapter다. */
@Component
class NtsBusinessVerificationHttpAdapter(
    @param:Qualifier("businessVerificationNtsRestClient")
    private val restClient: RestClient,
    private val properties: BusinessVerificationNtsProperties,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : NtsBusinessVerificationPort {
    private val boundedReader = BoundedOfficialApiJsonReader(objectMapper)

    override fun validate(command: NtsBusinessValidationCommand): NtsBusinessValidationResult {
        val root =
            post(
                VALIDATE_PATH,
                NtsValidationRequest(
                    businesses =
                        listOf(
                            NtsBusinessDescription(
                                b_no = command.businessNumber,
                                start_dt = command.openingDate,
                                p_nm = command.representativeName,
                            ),
                        ),
                ),
            )
        requireSuccessfulEnvelope(root)
        if (root.requiredInt("request_cnt") != 1 || root.requiredInt("valid_cnt") !in 0..1) invalidResponse()
        val item = root.singleItem(command.businessNumber)
        val validCode = item.requiredText("valid")
        if (validCode !in VALID_CODES) invalidResponse()
        if ((validCode == VALID_CODE && root.requiredInt("valid_cnt") != 1) ||
            (validCode == INVALID_CODE && root.requiredInt("valid_cnt") != 0)
        ) {
            invalidResponse()
        }
        return NtsBusinessValidationResult(validCode, OffsetDateTime.now(clock))
    }

    override fun findStatus(businessNumber: String): NtsBusinessStatusResult {
        if (!BUSINESS_NUMBER.matches(businessNumber)) throw IllegalArgumentException("Invalid business number")
        val root = post(STATUS_PATH, NtsStatusRequest(b_no = listOf(businessNumber)))
        requireSuccessfulEnvelope(root)
        if (root.requiredInt("request_cnt") != 1 || root.requiredInt("match_cnt") != 1) invalidResponse()
        val statusCode = root.singleItem(businessNumber).requiredText("b_stt_cd")
        if (statusCode !in STATUS_CODES) invalidResponse()
        return NtsBusinessStatusResult(statusCode, OffsetDateTime.now(clock))
    }

    private fun post(
        path: String,
        request: Any,
    ): JsonNode {
        if (!properties.isConfigured()) unavailable(BusinessVerificationFailureCategory.NTS_UNAVAILABLE)
        return try {
            restClient
                .post()
                .uri { builder ->
                    builder
                        .path(path)
                        .queryParam(SERVICE_KEY, "{serviceKey}")
                        .build(properties.serviceKey)
                }.contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(request)
                .exchangeForRequiredValue { _, response ->
                    if (!response.statusCode.is2xxSuccessful) {
                        val category =
                            if (response.statusCode.value() == 429) {
                                BusinessVerificationFailureCategory.NTS_RATE_LIMITED
                            } else if (response.statusCode.is5xxServerError || response.statusCode.value() == 408) {
                                BusinessVerificationFailureCategory.NTS_UNAVAILABLE
                            } else {
                                BusinessVerificationFailureCategory.NTS_INVALID_RESPONSE
                            }
                        unavailable(category)
                    }
                    boundedReader.read(response, properties.maxResponseBytes)
                }
        } catch (exception: OfficialBusinessVerificationException) {
            throw exception
        } catch (exception: ResourceAccessException) {
            unavailable(BusinessVerificationFailureCategory.NTS_UNAVAILABLE)
        } catch (exception: RuntimeException) {
            unavailable(BusinessVerificationFailureCategory.NTS_INVALID_RESPONSE)
        }
    }

    private fun requireSuccessfulEnvelope(root: JsonNode) {
        if (!root.isObject || root.requiredText("status_code") != "OK") invalidResponse()
    }

    private fun JsonNode.singleItem(expectedBusinessNumber: String): JsonNode {
        val data = path("data")
        if (!data.isArray || data.size() != 1) invalidResponse()
        val item = data[0]
        if (!item.isObject || item.requiredText("b_no") != expectedBusinessNumber) invalidResponse()
        return item
    }

    private fun JsonNode.requiredText(field: String): String {
        val node = path(field)
        if (!node.isTextual) invalidResponse()
        return node.asText().trim().takeIf(String::isNotEmpty) ?: invalidResponse()
    }

    private fun JsonNode.requiredInt(field: String): Int {
        val node = path(field)
        if (!node.isIntegralNumber) invalidResponse()
        return node.asInt()
    }

    private fun invalidResponse(): Nothing = unavailable(BusinessVerificationFailureCategory.NTS_INVALID_RESPONSE)

    private fun unavailable(category: BusinessVerificationFailureCategory): Nothing = throw OfficialBusinessVerificationException(category)

    private class NtsValidationRequest(
        val businesses: List<NtsBusinessDescription>,
    ) {
        override fun toString(): String = "NtsValidationRequest([REDACTED])"
    }

    private class NtsBusinessDescription(
        val b_no: String,
        val start_dt: String,
        val p_nm: String,
    ) {
        override fun toString(): String = "NtsBusinessDescription([REDACTED])"
    }

    private class NtsStatusRequest(
        val b_no: List<String>,
    ) {
        override fun toString(): String = "NtsStatusRequest([REDACTED])"
    }

    private companion object {
        const val VALIDATE_PATH = "/validate"
        const val STATUS_PATH = "/status"
        const val SERVICE_KEY = "serviceKey"
        const val VALID_CODE = "01"
        const val INVALID_CODE = "02"
        val VALID_CODES = setOf(VALID_CODE, INVALID_CODE)
        val STATUS_CODES = setOf("01", "02", "03")
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
    }
}
