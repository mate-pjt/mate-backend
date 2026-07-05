package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

/**
 * 면허제한 문자열에서 추출한 업종/면허 후보 하나다.
 *
 * code가 있으면 industries.code 기준 매핑을 우선 시도하고, 없으면 name으로 보조 매핑한다.
 */
data class ParsedIndustryCandidate(
    val rawText: String,
    val name: String?,
    val code: String?,
)
