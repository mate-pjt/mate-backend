package kr.co.mate.mate_api.application.port.out.bid.licenselimit.command

import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 파싱된 면허제한 item과 item 실패 목록을 DB 정규화 계층에 전달하는 command다.
 */
data class BidNoticeLicenseLimitNormalizeCommand(
    val sourcePayloadId: Long,
    val parsedItems: List<BidNoticeLicenseLimitNormalizeItem>,
    val itemFailures: List<BidNoticeLicenseLimitNormalizeFailure>,
    val itemCount: Int,
    val normalizedAt: OffsetDateTime,
)

/**
 * 정규화 저장 대상인 면허제한 item 한 건이다.
 */
data class BidNoticeLicenseLimitNormalizeItem(
    val itemIndex: Int,
    val bidNtceNo: String,
    val bidNtceOrd: String,
    val sourceItemKey: String,
    val groupNo: Int,
    val sequenceNo: Int,
    val requiredLicense: BidNoticeLicenseLimitIndustryCandidate?,
    val allowedIndustries: List<BidNoticeLicenseLimitIndustryCandidate>,
    val majorFieldRaw: String?,
    val rawLicenseName: String?,
    val rawItemJson: JsonNode,
)

/**
 * 정규화 저장 중 업종 마스터와 매칭해볼 면허/업종 후보 값이다.
 */
data class BidNoticeLicenseLimitIndustryCandidate(
    val rawText: String,
    val name: String?,
    val code: String?,
)

/**
 * parser가 item 단위로 발견한 실패를 DB 저장 계층에 전달하는 command 값이다.
 */
data class BidNoticeLicenseLimitNormalizeFailure(
    val itemIndex: Int,
    val sourceItemKey: String?,
    val bidNtceNo: String?,
    val bidNtceOrd: String?,
    val errorCode: String,
    val errorField: String?,
    val errorMessage: String,
    val rawItemJson: JsonNode,
)
