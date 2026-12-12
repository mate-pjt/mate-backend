package kr.co.mate.mate_api.adapter.out.http.nara.statistics

import kr.co.mate.mate_api.adapter.out.http.businessverification.BoundedOfficialApiJsonReader
import kr.co.mate.mate_api.adapter.out.http.businessverification.OfficialApiInvalidResponseException
import kr.co.mate.mate_api.adapter.out.http.businessverification.OfficialApiResponseTooLargeException
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsFailureCategory
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPort
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformanceValue
import kr.co.mate.mate_api.global.config.properties.PublicProcurementStatisticsProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigInteger
import java.time.Clock
import java.time.OffsetDateTime
import java.time.YearMonth
import kotlin.math.ceil

/** 공식 공공조달통계 공사실적 operation을 exact identity와 bounded 합계로 변환한다. */
@Component
class PublicProcurementStatisticsHttpAdapter(
    @param:Qualifier("publicProcurementStatisticsRestClient")
    private val restClient: RestClient,
    private val properties: PublicProcurementStatisticsProperties,
    objectMapper: ObjectMapper,
    private val clock: Clock,
) : PublicProcurementStatisticsPort {
    private val boundedReader = BoundedOfficialApiJsonReader(objectMapper)

    override fun findConstructionPerformance(query: PublicProcurementPerformanceQuery): PublicProcurementPerformanceResult {
        if (!properties.isConfigured()) return failure(PublicProcurementStatisticsFailureCategory.PERMANENT_CONFIGURATION)
        return try {
            val items = fetchAll(query)
            val checkedAt = OffsetDateTime.now(clock)
            if (items.isEmpty()) return PublicProcurementPerformanceResult.NoData(checkedAt)
            if (items.any { it.requiredText(CORPORATE_NUMBER, BUSINESS_NUMBER_LENGTH) != query.businessNumber.value }) {
                return PublicProcurementPerformanceResult.IdentityMismatch(checkedAt)
            }
            val aggregateRows = items.filter { it.requiredText(LINK_SYSTEM_NAME, MAX_LINK_SYSTEM_NAME) == ALL_SYSTEMS }
            if (aggregateRows.size != 1) invalidResponse()
            val aggregate = aggregateRows.single()
            PublicProcurementPerformanceResult.Found(
                checkedAt = checkedAt,
                value =
                    PublicProcurementPerformanceValue(
                        linkSystemName = ALL_SYSTEMS,
                        constructionContractCount = aggregate.nonNegativeInteger(CONSTRUCTION_COUNT, MAX_COUNT_DIGITS),
                        constructionContractAmount = aggregate.nonNegativeInteger(CONSTRUCTION_AMOUNT, MAX_AMOUNT_DIGITS),
                        observedAt = checkedAt,
                    ),
            )
        } catch (exception: StatisticsProviderException) {
            failure(exception.category)
        } catch (_: OfficialApiResponseTooLargeException) {
            failure(PublicProcurementStatisticsFailureCategory.BOUNDS_EXCEEDED)
        } catch (_: OfficialApiInvalidResponseException) {
            failure(PublicProcurementStatisticsFailureCategory.PERMANENT_RESPONSE)
        } catch (_: ResourceAccessException) {
            failure(PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE)
        } catch (_: RuntimeException) {
            failure(PublicProcurementStatisticsFailureCategory.PERMANENT_RESPONSE)
        }
    }

    /** totalCount를 고정하고 설정된 page·row 수까지만 원문 item을 모은다. */
    private fun fetchAll(query: PublicProcurementPerformanceQuery): List<JsonNode> {
        val first = fetchPage(query, 1)
        if (first.totalCount == 0) return emptyList()
        if (first.totalCount > properties.maxRows) boundsExceeded()
        val pageCount = ceil(first.totalCount.toDouble() / properties.pageSize).toInt()
        if (pageCount !in 1..properties.maxPages) boundsExceeded()
        val items = first.items.toMutableList()
        for (pageNumber in 2..pageCount) {
            val page = fetchPage(query, pageNumber)
            if (page.totalCount != first.totalCount) invalidResponse()
            items += page.items
            if (items.size > properties.maxRows) boundsExceeded()
        }
        if (items.size != first.totalCount) invalidResponse()
        return items
    }

    /** 확인된 query parameter만 보내고 body를 byte 상한 안에서 JSON으로 읽는다. */
    private fun fetchPage(
        query: PublicProcurementPerformanceQuery,
        pageNumber: Int,
    ): StatisticsPage {
        val root =
            restClient
                .get()
                .uri { builder ->
                    builder
                        .path(OPERATION_PATH)
                        .queryParam(SERVICE_KEY, "{serviceKey}")
                        .queryParam(SEARCH_MONTH_BEGIN, query.periodStart.toCompactText())
                        .queryParam(SEARCH_MONTH_END, query.periodEnd.toCompactText())
                        .queryParam(CORPORATE_NUMBER, query.businessNumber.value)
                        .queryParam(TYPE, JSON)
                        .queryParam(PAGE_NO, pageNumber)
                        .queryParam(NUM_OF_ROWS, properties.pageSize)
                        .build(properties.serviceKey)
                }.accept(MediaType.APPLICATION_JSON)
                .exchangeForRequiredValue { _, response ->
                    if (!response.statusCode.is2xxSuccessful) classifyHttpFailure(response.statusCode.value())
                    boundedReader.read(response, properties.maxResponseBytes)
                }
        return parsePage(root)
    }

    /** 공식 success/error envelope를 원문 메시지 없이 page 상태로 축약한다. */
    private fun parsePage(root: JsonNode): StatisticsPage {
        val response = root.path(RESPONSE)
        if (!response.isObject) {
            val code = root.path(ERROR_ENVELOPE).path(HEADER).textOrNull(RESULT_CODE)
            return parseFailureCode(code)
        }
        val code = response.path(HEADER).textOrNull(RESULT_CODE) ?: invalidResponse()
        if (code == NO_DATA_CODE) return StatisticsPage(0, emptyList())
        if (code != SUCCESS_CODE) return parseFailureCode(code)
        val body = response.path(BODY)
        if (!body.isObject) invalidResponse()
        val totalCount = body.nonNegativeInt(TOTAL_COUNT)
        val items = body.path(ITEMS).asItems()
        if (items.size > totalCount || items.any { !it.isObject }) invalidResponse()
        return StatisticsPage(totalCount, items)
    }

    private fun parseFailureCode(code: String?): StatisticsPage =
        when (code) {
            NO_DATA_CODE -> StatisticsPage(0, emptyList())
            RATE_LIMIT_CODE, PER_SECOND_RATE_LIMIT_CODE -> fail(PublicProcurementStatisticsFailureCategory.TRANSIENT_RATE_LIMITED)
            APPLICATION_ERROR_CODE, TEMPORARY_ERROR_CODE, TIMEOUT_ERROR_CODE ->
                fail(PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE)

            else -> invalidResponse()
        }

    private fun classifyHttpFailure(status: Int): Nothing =
        when {
            status == 429 -> fail(PublicProcurementStatisticsFailureCategory.TRANSIENT_RATE_LIMITED)
            status == 408 || status >= 500 -> fail(PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE)
            else -> fail(PublicProcurementStatisticsFailureCategory.PERMANENT_RESPONSE)
        }

    private fun JsonNode.asItems(): List<JsonNode> {
        if (isMissingNode || isNull) return emptyList()
        if (isArray) return toList()
        if (!isObject) invalidResponse()
        val item = path(ITEM)
        return when {
            item.isMissingNode || item.isNull -> emptyList()
            item.isArray -> item.toList()
            item.isObject -> listOf(item)
            else -> invalidResponse()
        }
    }

    private fun JsonNode.requiredText(
        field: String,
        maxLength: Int,
    ): String {
        val value = textOrNull(field) ?: invalidResponse()
        if (value.length > maxLength || value.any(Char::isISOControl)) invalidResponse()
        return value
    }

    private fun JsonNode.textOrNull(field: String): String? {
        val node = path(field)
        if (!node.isString) return null
        return node.stringValue().trim().takeIf(String::isNotEmpty)
    }

    private fun JsonNode.nonNegativeInt(field: String): Int {
        val value = integerText(field, MAX_TOTAL_COUNT_DIGITS).toIntOrNull() ?: invalidResponse()
        if (value < 0) invalidResponse()
        return value
    }

    private fun JsonNode.nonNegativeInteger(
        field: String,
        maxDigits: Int,
    ): BigInteger = integerText(field, maxDigits).toBigInteger()

    private fun JsonNode.integerText(
        field: String,
        maxDigits: Int,
    ): String {
        val node = path(field)
        val text =
            when {
                node.isIntegralNumber -> node.bigIntegerValue().toString()
                node.isString -> node.stringValue().trim()
                else -> invalidResponse()
            }
        if (!NON_NEGATIVE_INTEGER.matches(text) || text.length > maxDigits) invalidResponse()
        return text
    }

    private fun YearMonth.toCompactText(): String = "%04d%02d".format(year, monthValue)

    private fun failure(category: PublicProcurementStatisticsFailureCategory): PublicProcurementPerformanceResult.ProviderFailure =
        PublicProcurementPerformanceResult.ProviderFailure(OffsetDateTime.now(clock), category)

    private fun invalidResponse(): Nothing = fail(PublicProcurementStatisticsFailureCategory.PERMANENT_RESPONSE)

    private fun boundsExceeded(): Nothing = fail(PublicProcurementStatisticsFailureCategory.BOUNDS_EXCEEDED)

    private fun fail(category: PublicProcurementStatisticsFailureCategory): Nothing = throw StatisticsProviderException(category)

    private data class StatisticsPage(
        val totalCount: Int,
        val items: List<JsonNode>,
    )

    private class StatisticsProviderException(
        val category: PublicProcurementStatisticsFailureCategory,
    ) : RuntimeException("Public procurement statistics provider failure")

    private companion object {
        const val OPERATION_PATH = "/getPrcrmntEntrprsAccotBsnsObjAccotArslt"
        const val SERVICE_KEY = "serviceKey"
        const val SEARCH_MONTH_BEGIN = "srchBssYmBgn"
        const val SEARCH_MONTH_END = "srchBssYmEnd"
        const val CORPORATE_NUMBER = "corpUntyNo"
        const val TYPE = "type"
        const val PAGE_NO = "pageNo"
        const val NUM_OF_ROWS = "numOfRows"
        const val JSON = "json"
        const val RESPONSE = "response"
        const val HEADER = "header"
        const val BODY = "body"
        const val ITEMS = "items"
        const val ITEM = "item"
        const val TOTAL_COUNT = "totalCount"
        const val RESULT_CODE = "resultCode"
        const val ERROR_ENVELOPE = "nkoneps.com.response.ResponseError"
        const val LINK_SYSTEM_NAME = "linkSystmNm"
        const val CONSTRUCTION_COUNT = "cnstwkArsltNum"
        const val CONSTRUCTION_AMOUNT = "cnstwkArsltAmt"
        const val ALL_SYSTEMS = "전체"
        const val SUCCESS_CODE = "00"
        const val APPLICATION_ERROR_CODE = "01"
        const val TEMPORARY_ERROR_CODE = "02"
        const val NO_DATA_CODE = "03"
        const val TIMEOUT_ERROR_CODE = "05"
        const val RATE_LIMIT_CODE = "22"
        const val PER_SECOND_RATE_LIMIT_CODE = "23"
        const val BUSINESS_NUMBER_LENGTH = 10
        const val MAX_LINK_SYSTEM_NAME = 200
        const val MAX_COUNT_DIGITS = 25
        const val MAX_AMOUNT_DIGITS = 30
        const val MAX_TOTAL_COUNT_DIGITS = 9
        val NON_NEGATIVE_INTEGER = Regex("^(0|[1-9][0-9]*)$")
    }
}
