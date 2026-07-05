package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

import tools.jackson.databind.JsonNode

/**
 * 나라장터 면허제한 item 하나를 Mate가 이해하는 중간 형태로 해석한 결과다.
 *
 * groupNo는 서로 OR 관계이고, 같은 groupNo 안의 sequenceNo는 AND 관계다.
 */
data class NaraBidNoticeLicenseLimitParsedItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val sourceItemKey: String,
    val groupNo: Int,
    val sequenceNo: Int,
    val requiredLicense: ParsedIndustryCandidate?,
    val allowedIndustries: List<ParsedIndustryCandidate>,
    val majorFieldRaw: String?,
    val rawLicenseName: String?,
    val rawAllowedIndustryList: String?,
    val rawItemJson: JsonNode,
)
