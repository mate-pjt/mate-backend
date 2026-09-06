package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import tools.jackson.databind.annotation.JsonDeserialize
import java.time.OffsetDateTime

/**
 * 규칙 생성의 JSON 입력이다. 필수값 누락·타입·enum binding 오류는 기존 C001을 사용한다.
 * Long으로 읽힌 value의 양수·Int32·환산 범위 오류는 application이 BDR001로 처리한다.
 */
data class CreateBidDeadlineReminderRuleRequest(
    @param:JsonDeserialize(using = BidDeadlineReminderIntegerDeserializer::class)
    val value: Long,
    @param:JsonDeserialize(using = BidDeadlineReminderUnitDeserializer::class)
    val unit: BidDeadlineReminderUnit,
)

/** 수정 JSON 입력이다. expectedRevision의 양수 검증은 application의 일반 입력 계약(C001)이 소유한다. */
data class UpdateBidDeadlineReminderRuleRequest(
    @param:JsonDeserialize(using = BidDeadlineReminderIntegerDeserializer::class)
    val value: Long,
    @param:JsonDeserialize(using = BidDeadlineReminderUnitDeserializer::class)
    val unit: BidDeadlineReminderUnit,
    @param:JsonDeserialize(using = BidDeadlineReminderIntegerDeserializer::class)
    val expectedRevision: Long,
)

/** 저장된 관리자 규칙의 HTTP 표시값이다. value와 offsetMinutes는 Int32 범위다. */
data class BidDeadlineReminderRuleResponse(
    val id: Long,
    val value: Int,
    val unit: BidDeadlineReminderUnit,
    val offsetMinutes: Int,
    val effectiveFrom: OffsetDateTime,
    val revision: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
