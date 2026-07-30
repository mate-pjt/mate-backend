package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountCollectionTargetAdminSort
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminPageQuery
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountManualCollectionAdminSort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.format.annotation.DateTimeFormat
import java.time.OffsetDateTime

data class BidNoticeBaseAmountCollectionTargetAdminPageRequest(
    val technicalStatus: BidNoticeBaseAmountTechnicalStatus? = null,
    val businessStatus: String? = null,
    val targetType: BidNoticeBaseAmountCollectionTargetType? = null,
    val bidNoticeNo: String? = null,
    val keyword: String? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    val lastFailureFrom: OffsetDateTime? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    val lastFailureTo: OffsetDateTime? = null,
    @field:Min(0)
    val page: Int = BidNoticeBaseAmountCollectionTargetAdminPageQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(100)
    val size: Int = BidNoticeBaseAmountCollectionTargetAdminPageQuery.DEFAULT_SIZE,
    val sort: String = BidNoticeBaseAmountCollectionTargetAdminSort.LAST_FAILURE_DESC.parameterValue,
)

fun BidNoticeBaseAmountCollectionTargetAdminPageRequest.toQuery(): BidNoticeBaseAmountCollectionTargetAdminPageQuery {
    validatePage(page, size, BidNoticeBaseAmountCollectionTargetAdminPageQuery.MAX_SIZE)
    validateRange(lastFailureFrom, lastFailureTo, "lastFailureFrom", "lastFailureTo")
    val normalizedBusinessStatus = businessStatus?.trim()?.takeIf(String::isNotEmpty)
    if (normalizedBusinessStatus != null && normalizedBusinessStatus !in allowedBusinessStatuses(targetType)) {
        invalidInput("targetType에 맞지 않는 businessStatus입니다. businessStatus=$normalizedBusinessStatus")
    }
    return BidNoticeBaseAmountCollectionTargetAdminPageQuery(
        technicalStatus = technicalStatus,
        businessStatus = normalizedBusinessStatus,
        targetType = targetType,
        bidNoticeNo = bidNoticeNo.normalized(),
        keyword = keyword.normalized(),
        lastFailureFrom = lastFailureFrom,
        lastFailureTo = lastFailureTo,
        page = page,
        size = size,
        sort =
            BidNoticeBaseAmountCollectionTargetAdminSort.entries.firstOrNull { it.parameterValue == sort }
                ?: invalidInput("지원하지 않는 sort입니다. sort=$sort"),
    )
}

data class BidNoticeBaseAmountManualCollectionAdminPageRequest(
    val status: BidNoticeBaseAmountManualCollectionStatus? = null,
    val targetType: BidNoticeBaseAmountCollectionTargetType? = null,
    val bidNoticeNo: String? = null,
    val keyword: String? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    val requestedFrom: OffsetDateTime? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    val requestedTo: OffsetDateTime? = null,
    val requestedBy: String? = null,
    @field:Min(0)
    val page: Int = BidNoticeBaseAmountManualCollectionAdminPageQuery.DEFAULT_PAGE,
    @field:Min(1)
    @field:Max(100)
    val size: Int = BidNoticeBaseAmountManualCollectionAdminPageQuery.DEFAULT_SIZE,
    val sort: String = BidNoticeBaseAmountManualCollectionAdminSort.CREATED_DESC.parameterValue,
)

fun BidNoticeBaseAmountManualCollectionAdminPageRequest.toQuery(): BidNoticeBaseAmountManualCollectionAdminPageQuery {
    validatePage(page, size, BidNoticeBaseAmountManualCollectionAdminPageQuery.MAX_SIZE)
    validateRange(requestedFrom, requestedTo, "requestedFrom", "requestedTo")
    return BidNoticeBaseAmountManualCollectionAdminPageQuery(
        status = status,
        targetType = targetType,
        bidNoticeNo = bidNoticeNo.normalized(),
        keyword = keyword.normalized(),
        requestedFrom = requestedFrom,
        requestedTo = requestedTo,
        requestedBy = requestedBy.normalized(),
        page = page,
        size = size,
        sort =
            BidNoticeBaseAmountManualCollectionAdminSort.entries.firstOrNull { it.parameterValue == sort }
                ?: invalidInput("지원하지 않는 sort입니다. sort=$sort"),
    )
}

private fun validatePage(
    page: Int,
    size: Int,
    maxSize: Int,
) {
    if (page < 0 || size !in 1..maxSize || page.toLong() * size > Int.MAX_VALUE) {
        invalidInput("page와 size가 허용 범위를 벗어났습니다.")
    }
}

private fun validateRange(
    from: OffsetDateTime?,
    to: OffsetDateTime?,
    fromName: String,
    toName: String,
) {
    if (from != null && to != null && from.isAfter(to)) {
        invalidInput("${fromName}은 ${toName}보다 늦을 수 없습니다.")
    }
}

private fun allowedBusinessStatuses(targetType: BidNoticeBaseAmountCollectionTargetType?): Set<String> =
    when (targetType) {
        BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT ->
            BidNoticeBaseAmountPublicationStatus.entries.mapTo(mutableSetOf()) { it.name }
        BidNoticeBaseAmountCollectionTargetType.A_VALUE ->
            BidNoticeAValueAcquisitionStatus.entries.mapTo(mutableSetOf()) { it.name }
        null ->
            buildSet {
                BidNoticeBaseAmountPublicationStatus.entries.forEach { add(it.name) }
                BidNoticeAValueAcquisitionStatus.entries.forEach { add(it.name) }
            }
    }

private fun String?.normalized(): String? = this?.trim()?.takeIf(String::isNotEmpty)

private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
