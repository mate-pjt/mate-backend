package kr.co.mate.mate_api.adapter.out.http.businessverification

import org.springframework.http.client.ClientHttpResponse
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/** 공식 API 응답을 정해진 byte 수까지만 읽어 과대·비정상 응답이 heap을 점유하지 못하게 한다. */
class BoundedOfficialApiJsonReader(
    private val objectMapper: ObjectMapper,
) {
    fun read(
        response: ClientHttpResponse,
        maxResponseBytes: Int,
    ): JsonNode {
        val contentLength = response.headers.contentLength
        if (contentLength > maxResponseBytes) throw OfficialApiResponseTooLargeException()
        val bytes = response.body.readNBytes(maxResponseBytes + 1)
        if (bytes.size > maxResponseBytes) throw OfficialApiResponseTooLargeException()
        if (bytes.isEmpty()) throw OfficialApiInvalidResponseException()
        return runCatching { objectMapper.readTree(bytes) }
            .getOrElse { throw OfficialApiInvalidResponseException() }
            ?: throw OfficialApiInvalidResponseException()
    }
}

class OfficialApiResponseTooLargeException : RuntimeException("Official API response exceeded the configured limit")

class OfficialApiInvalidResponseException : RuntimeException("Official API returned an invalid response")
