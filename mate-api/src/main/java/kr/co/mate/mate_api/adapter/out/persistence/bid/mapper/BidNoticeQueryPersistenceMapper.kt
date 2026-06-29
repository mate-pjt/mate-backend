package kr.co.mate.mate_api.adapter.out.persistence.bid.mapper

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticesRecord
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * jOOQ `bid_notices` record를 목록 조회 read model로 바꾼다.
 *
 * `BidNoticeQueryPersistenceAdapter.findPage`가 DB row를 adapter 밖으로 내보내기 직전에 사용한다.
 */
fun BidNoticesRecord.toSummaryReadModel(zoneId: ZoneId): BidNoticeSummaryReadModel =
    BidNoticeSummaryReadModel(
        id = required(id, "저장된 공고 ID가 없습니다."),
        bidNtceNo = required(bidNtceNo, "저장된 공고번호가 없습니다."),
        bidNtceOrd = required(bidNtceOrd, "저장된 공고차수가 없습니다."),
        noticeName = required(noticeName, "저장된 공고명이 없습니다."),
        bidType = bidType.toEnum<BidType>("저장된 공고 유형이 올바르지 않습니다."),
        status = status.toEnum<BidNoticeStatus>("저장된 공고 상태가 올바르지 않습니다."),
        noticeAgencyName = orderAgencyName,
        demandAgencyName = demandAgencyName,
        bidBeginAt = bidBeginDate.toApplicationLocalDateTime(zoneId),
        bidCloseAt = bidEndDate.toApplicationLocalDateTime(zoneId),
        openAt = openDate.toApplicationLocalDateTime(zoneId),
        budgetAmount = budgetAmount?.let { Money.wons(it) },
        estimatedPrice = estimatedPrice?.let { Money.wons(it) },
        basePrice = basePrice?.let { Money.wons(it) },
        lowerBoundRate = lowerBoundRate,
    )

/**
 * jOOQ `bid_notices` record를 상세 조회 read model로 바꾼다.
 *
 * DB row 하나를 화면 섹션 구조로 나누기 전의 application read model로 접어 넣는다.
 */
fun BidNoticesRecord.toDetailReadModel(zoneId: ZoneId): BidNoticeDetailReadModel =
    BidNoticeDetailReadModel(
        id = required(id, "저장된 공고 ID가 없습니다."),
        bidNtceNo = required(bidNtceNo, "저장된 공고번호가 없습니다."),
        bidNtceOrd = required(bidNtceOrd, "저장된 공고차수가 없습니다."),
        noticeName = required(noticeName, "저장된 공고명이 없습니다."),
        bidType = bidType.toEnum<BidType>("저장된 공고 유형이 올바르지 않습니다."),
        status = status.toEnum<BidNoticeStatus>("저장된 공고 상태가 올바르지 않습니다."),
        bidBeginAt = bidBeginDate.toApplicationLocalDateTime(zoneId),
        bidCloseAt = bidEndDate.toApplicationLocalDateTime(zoneId),
        openAt = openDate.toApplicationLocalDateTime(zoneId),
        noticeAgencyName = orderAgencyName,
        demandAgencyName = demandAgencyName,
        orderingRegionName = orderingRegionName,
        budgetAmount = budgetAmount?.let { Money.wons(it) },
        estimatedPrice = estimatedPrice?.let { Money.wons(it) },
        basePrice = basePrice?.let { Money.wons(it) },
        contractMethod = contractMethod.toNullableEnum<ContractMethod>("저장된 계약 방식이 올바르지 않습니다."),
        successfulBidMethod = successfulBidMethod,
        lowerBoundRate = lowerBoundRate,
        hasAValue = hasAValue ?: false,
        pureConstructionCost = pureConstructionCost?.let { Money.wons(it) },
        isLocalRestricted = isLocalRestricted ?: false,
        isIndustryRestricted = isIndustryRestricted ?: false,
        isSiteExplanationRequired = isSiteExplanationRequired ?: false,
        isJointVentureMandatory = isJointVentureMandatory ?: false,
        isPqRequired = isPqRequired ?: false,
        isPerformanceRecordRequired = isPerformanceRecordRequired ?: false,
        isCrossMarketAllowed = isCrossMarketAllowed ?: false,
        isDetailedBid = isDetailedBid ?: false,
        bidMethod = bidMethod,
        jointVentureMethod = jointVentureMethod,
        noticeUrl = noticeUrl,
    )

private fun OffsetDateTime?.toApplicationLocalDateTime(zoneId: ZoneId) = this?.atZoneSameInstant(zoneId)?.toLocalDateTime()

private inline fun <reified T : Enum<T>> String?.toEnum(message: String): T {
    val value = required(this, message)
    return try {
        enumValueOf<T>(value)
    } catch (exception: IllegalArgumentException) {
        persistenceError(message)
    }
}

private inline fun <reified T : Enum<T>> String?.toNullableEnum(message: String): T? =
    this?.let { value ->
        try {
            enumValueOf<T>(value)
        } catch (exception: IllegalArgumentException) {
            persistenceError(message)
        }
    }

private fun <T : Any> required(
    value: T?,
    message: String,
): T = value ?: persistenceError(message)

private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
