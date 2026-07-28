package kr.co.mate.mate_api.application.port.out.bid.baseamount.result

import java.time.OffsetDateTime

/** 파서가 공식 A 필드와 새 후보를 구분할 때 사용하는 승인 정의다. */
data class BidNoticeAValueComponentDefinitionResult(
    val id: Long,
    val sourceAmountField: String,
    val inclusionMode: String,
    val sourceFlagField: String?,
    val effectiveFrom: OffsetDateTime?,
    val effectiveTo: OffsetDateTime?,
)
