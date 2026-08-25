package kr.co.mate.mate_api.adapter.out.http.nara.company

import kr.co.mate.mate_api.adapter.out.http.businessverification.BoundedOfficialApiJsonReader
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyInformationPort
import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.NaraRegisteredIndustry
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryProviderFailureCategory
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustrySourceRow
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNaraProperties
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.OffsetDateTime
import kotlin.math.ceil

/** 나라장터에서 요청한 사업자번호와 일치하는 회사 기본정보와 업종을 제한된 건수 안에서 조회한다. */
@Component
class NaraCompanyInformationHttpAdapter(
    @param:Qualifier("businessVerificationNaraRestClient")
    private val restClient: RestClient,
    private val properties: BusinessVerificationNaraProperties,
    objectMapper: ObjectMapper,
    private val clock: Clock,
) : NaraCompanyInformationPort,
    NaraCompanyBasicInformationLookupPort,
    NaraRegisteredIndustryLookupPort {
    private val boundedReader = BoundedOfficialApiJsonReader(objectMapper)

    override fun findByBusinessNumber(businessNumber: String): NaraCompanyLookupResult {
        if (!BUSINESS_NUMBER.matches(businessNumber)) throw IllegalArgumentException("Invalid business number")
        return when (val basic = fetchBasic(businessNumber)) {
            is NaraCompanyBasicInformationLookupResult.NotRegistered -> NaraCompanyLookupResult.NotRegistered(basic.checkedAt)
            is NaraCompanyBasicInformationLookupResult.ProviderFailure ->
                throw OfficialBusinessVerificationException(basic.category.toBusinessVerificationCategory())
            is NaraCompanyBasicInformationLookupResult.Found ->
                NaraCompanyLookupResult.Registered(
                    checkedAt = basic.checkedAt,
                    companyName = basic.companyName,
                    representativeName = basic.representativeName,
                    baseAddress = basic.baseAddress,
                    detailAddress = basic.detailAddress,
                    telephoneNumber = basic.telephoneNumber,
                    industries = fetchAllIndustries(businessNumber),
                )
        }
    }

    /** 기본정보 API 실패가 업종 결과를 지우지 않도록 가입 보강용 결과로 안전하게 분류한다. */
    override fun findBasicByBusinessNumber(businessNumber: String): NaraCompanyBasicInformationLookupResult {
        require(BUSINESS_NUMBER.matches(businessNumber)) { "Invalid business number" }
        return try {
            fetchBasic(businessNumber)
        } catch (exception: OfficialBusinessVerificationException) {
            NaraCompanyBasicInformationLookupResult.ProviderFailure(
                checkedAt = OffsetDateTime.now(clock),
                category = exception.failureCategory.toIndustryFailureCategory(),
            )
        }
    }

    /** 기본정보가 정확히 한 회사와 일치할 때만 가입 화면에 사용할 값으로 변환한다. */
    private fun fetchBasic(businessNumber: String): NaraCompanyBasicInformationLookupResult {
        val basicPage = fetchPage(BASIC_PATH, BASIC_INQUIRY_DIV, businessNumber, 1)
        val checkedAt = OffsetDateTime.now(clock)
        if (basicPage.totalCount == 0) return NaraCompanyBasicInformationLookupResult.NotRegistered(checkedAt)
        val matchingBasics = basicPage.items.filter { it.requiredText("bizno") == businessNumber }
        if (basicPage.totalCount != 1 || matchingBasics.size != 1) invalidResponse()
        val basic = matchingBasics.single()
        return NaraCompanyBasicInformationLookupResult.Found(
            checkedAt = checkedAt,
            companyName = basic.optionalText("corpNm", 200),
            representativeName = basic.optionalText("ceoNm", 100),
            baseAddress = basic.optionalText("adrs", 500),
            detailAddress = basic.optionalText("dtlAdrs", 500),
            telephoneNumber = basic.optionalText("telNo", 30),
        )
    }

    override fun findAllByBusinessNumber(businessNumber: String): NaraRegisteredIndustryLookupResult {
        require(BUSINESS_NUMBER.matches(businessNumber)) { "Invalid business number" }
        return try {
            val items = fetchAllIndustryItems(businessNumber, MAX_PROFILE_INDUSTRY_ROWS)
            val checkedAt = OffsetDateTime.now(clock)
            if (items.isEmpty()) {
                NaraRegisteredIndustryLookupResult.NoData(checkedAt)
            } else if (items.any { it.requiredText("bizno") != businessNumber }) {
                NaraRegisteredIndustryLookupResult.IdentityMismatch(checkedAt)
            } else {
                NaraRegisteredIndustryLookupResult.Found(
                    checkedAt = checkedAt,
                    rows = items.mapIndexed { index, item -> item.toIndustrySourceRow(index + 1) },
                )
            }
        } catch (_: NaraIndustryBoundsException) {
            NaraRegisteredIndustryLookupResult.ProviderFailure(
                OffsetDateTime.now(clock),
                NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED,
            )
        } catch (exception: OfficialBusinessVerificationException) {
            NaraRegisteredIndustryLookupResult.ProviderFailure(
                checkedAt = OffsetDateTime.now(clock),
                category = exception.failureCategory.toIndustryFailureCategory(),
            )
        }
    }

    private fun fetchAllIndustries(businessNumber: String): List<NaraRegisteredIndustry> {
        val items =
            try {
                fetchAllIndustryItems(businessNumber)
            } catch (_: NaraIndustryBoundsException) {
                invalidResponse()
            }

        val seenCodes = mutableSetOf<String>()
        return items.mapIndexed { index, item ->
            if (item.requiredText("bizno") != businessNumber) invalidResponse()
            val code = item.requiredText("indstrytyCd")
            if (!INDUSTRY_CODE.matches(code) || !seenCodes.add(code)) invalidResponse()
            val representative =
                when (item.requiredText("rprsntIndstrytyYn")) {
                    "Y" -> true
                    "N" -> false
                    else -> invalidResponse()
                }
            NaraRegisteredIndustry(
                registrationOrder = index + 1,
                code = code,
                sourceName = item.optionalText("indstrytyNm", 200),
                representative = representative,
            )
        }
    }

    private fun fetchAllIndustryItems(
        businessNumber: String,
        maxItemCount: Int? = null,
    ): List<JsonNode> {
        val first = fetchPage(INDUSTRY_PATH, INDUSTRY_INQUIRY_DIV, businessNumber, 1)
        if (first.totalCount == 0) return emptyList()
        if (maxItemCount != null && first.totalCount > maxItemCount) throw NaraIndustryBoundsException()
        val pageCount = ceil(first.totalCount.toDouble() / properties.pageSize).toInt()
        if (pageCount !in 1..properties.maxPages) throw NaraIndustryBoundsException()
        val items = first.items.toMutableList()
        for (pageNumber in 2..pageCount) {
            val page = fetchPage(INDUSTRY_PATH, INDUSTRY_INQUIRY_DIV, businessNumber, pageNumber)
            if (page.totalCount != first.totalCount) invalidResponse()
            items += page.items
        }
        if (items.size != first.totalCount) invalidResponse()
        return items
    }

    private fun JsonNode.toIndustrySourceRow(registrationOrder: Int): NaraRegisteredIndustrySourceRow {
        val code = requiredText("indstrytyCd")
        if (!INDUSTRY_CODE.matches(code)) invalidResponse()
        val representative =
            when (requiredText("rprsntIndstrytyYn")) {
                "Y" -> true
                "N" -> false
                else -> invalidResponse()
            }
        return NaraRegisteredIndustrySourceRow(
            registrationOrder = registrationOrder,
            code = code,
            sourceName = optionalText("indstrytyNm", 200),
            representative = representative,
        )
    }

    private fun BusinessVerificationFailureCategory.toIndustryFailureCategory(): NaraRegisteredIndustryProviderFailureCategory =
        when (this) {
            BusinessVerificationFailureCategory.NARA_UNAVAILABLE ->
                NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE

            BusinessVerificationFailureCategory.NARA_RATE_LIMITED ->
                NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_RATE_LIMITED

            else -> NaraRegisteredIndustryProviderFailureCategory.PERMANENT_RESPONSE
        }

    private fun NaraRegisteredIndustryProviderFailureCategory.toBusinessVerificationCategory(): BusinessVerificationFailureCategory =
        when (this) {
            NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE ->
                BusinessVerificationFailureCategory.NARA_UNAVAILABLE
            NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_RATE_LIMITED ->
                BusinessVerificationFailureCategory.NARA_RATE_LIMITED
            NaraRegisteredIndustryProviderFailureCategory.PERMANENT_RESPONSE,
            NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED,
            -> BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE
        }

    private fun fetchPage(
        path: String,
        inquiryDivision: String,
        businessNumber: String,
        pageNumber: Int,
    ): NaraPage {
        if (!properties.isConfigured()) unavailable(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
        val root =
            try {
                restClient
                    .get()
                    .uri { builder ->
                        builder
                            .path(path)
                            .queryParam(SERVICE_KEY, "{serviceKey}")
                            .queryParam(TYPE, JSON)
                            .queryParam(PAGE_NO, pageNumber)
                            .queryParam(NUM_OF_ROWS, properties.pageSize)
                            .queryParam(INQUIRY_DIV, inquiryDivision)
                            .queryParam(BUSINESS_NUMBER_PARAM, businessNumber)
                            .build(properties.serviceKey)
                    }.accept(MediaType.APPLICATION_JSON)
                    .exchangeForRequiredValue { _, response ->
                        if (!response.statusCode.is2xxSuccessful) {
                            val category =
                                if (response.statusCode.value() == 429) {
                                    BusinessVerificationFailureCategory.NARA_RATE_LIMITED
                                } else if (response.statusCode.is5xxServerError || response.statusCode.value() == 408) {
                                    BusinessVerificationFailureCategory.NARA_UNAVAILABLE
                                } else {
                                    BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE
                                }
                            unavailable(category)
                        }
                        boundedReader.read(response, properties.maxResponseBytes)
                    }
            } catch (exception: OfficialBusinessVerificationException) {
                throw exception
            } catch (exception: ResourceAccessException) {
                unavailable(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
            } catch (exception: RuntimeException) {
                unavailable(BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE)
            }
        return parsePage(root)
    }

    private fun parsePage(root: JsonNode): NaraPage {
        val response = root.path("response")
        if (!response.isObject) {
            val errorCode = root.path(ERROR_ENVELOPE).path("header").textOrNull("resultCode")
            return when (errorCode) {
                NO_DATA_CODE -> NaraPage(0, emptyList())
                RATE_LIMIT_CODE, PER_SECOND_RATE_LIMIT_CODE ->
                    unavailable(BusinessVerificationFailureCategory.NARA_RATE_LIMITED)
                APPLICATION_ERROR_CODE, TEMPORARY_ERROR_CODE, TIMEOUT_ERROR_CODE ->
                    unavailable(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
                else -> invalidResponse()
            }
        }
        val header = response.path("header")
        val resultCode = header.textOrNull("resultCode") ?: invalidResponse()
        if (resultCode == NO_DATA_CODE) return NaraPage(0, emptyList())
        if (resultCode != SUCCESS_CODE) {
            when (resultCode) {
                RATE_LIMIT_CODE, PER_SECOND_RATE_LIMIT_CODE ->
                    unavailable(BusinessVerificationFailureCategory.NARA_RATE_LIMITED)
                APPLICATION_ERROR_CODE, TEMPORARY_ERROR_CODE, TIMEOUT_ERROR_CODE ->
                    unavailable(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
                else -> invalidResponse()
            }
        }
        val body = response.path("body")
        if (!body.isObject) invalidResponse()
        val totalCount = body.nonNegativeInt("totalCount")
        val items = body.path("items").asItems()
        if (items.size > totalCount || items.any { !it.isObject }) invalidResponse()
        return NaraPage(totalCount, items)
    }

    private fun JsonNode.asItems(): List<JsonNode> {
        if (isMissingNode || isNull) return emptyList()
        if (isArray) return toList()
        if (!isObject) invalidResponse()
        val item = path("item")
        return when {
            item.isMissingNode || item.isNull -> emptyList()
            item.isArray -> item.toList()
            item.isObject -> listOf(item)
            else -> invalidResponse()
        }
    }

    private fun JsonNode.requiredText(field: String): String = textOrNull(field) ?: invalidResponse()

    private fun JsonNode.optionalText(
        field: String,
        maxLength: Int,
    ): String? {
        val node = path(field)
        if (node.isMissingNode || node.isNull) return null
        if (!node.isTextual) invalidResponse()
        val value = node.asText().trim()
        if (value.isEmpty()) return null
        if (value.length > maxLength || value.any(Char::isISOControl)) invalidResponse()
        return value
    }

    private fun JsonNode.textOrNull(field: String): String? {
        val node = path(field)
        if (!node.isTextual) return null
        return node.asText().trim().takeIf(String::isNotEmpty)
    }

    private fun JsonNode.nonNegativeInt(field: String): Int {
        val node = path(field)
        val value =
            when {
                node.isIntegralNumber -> node.asInt()
                node.isTextual && node.asText().matches(NON_NEGATIVE_INTEGER) -> node.asText().toIntOrNull()
                else -> null
            } ?: invalidResponse()
        if (value < 0) invalidResponse()
        return value
    }

    private fun invalidResponse(): Nothing = unavailable(BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE)

    private fun unavailable(category: BusinessVerificationFailureCategory): Nothing = throw OfficialBusinessVerificationException(category)

    private data class NaraPage(
        val totalCount: Int,
        val items: List<JsonNode>,
    )

    private class NaraIndustryBoundsException : RuntimeException()

    private companion object {
        const val BASIC_PATH = "/getPrcrmntCorpBasicInfo02"
        const val INDUSTRY_PATH = "/getPrcrmntCorpIndstrytyInfo02"
        const val BASIC_INQUIRY_DIV = "3"
        const val INDUSTRY_INQUIRY_DIV = "1"
        const val SERVICE_KEY = "serviceKey"
        const val TYPE = "type"
        const val PAGE_NO = "pageNo"
        const val NUM_OF_ROWS = "numOfRows"
        const val INQUIRY_DIV = "inqryDiv"
        const val BUSINESS_NUMBER_PARAM = "bizno"
        const val JSON = "json"
        const val ERROR_ENVELOPE = "nkoneps.com.response.ResponseError"
        const val SUCCESS_CODE = "00"
        const val APPLICATION_ERROR_CODE = "01"
        const val TEMPORARY_ERROR_CODE = "02"
        const val NO_DATA_CODE = "03"
        const val TIMEOUT_ERROR_CODE = "05"
        const val RATE_LIMIT_CODE = "22"
        const val PER_SECOND_RATE_LIMIT_CODE = "23"
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
        val INDUSTRY_CODE = Regex("^[0-9]{4}$")
        val NON_NEGATIVE_INTEGER = Regex("^(0|[1-9][0-9]*)$")
        const val MAX_PROFILE_INDUSTRY_ROWS = 2000
    }
}
