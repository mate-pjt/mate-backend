package kr.co.mate.mate_api.adapter.out.persistence.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountNormalizationEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountNormalizeFailure
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNotice
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountNoticeKey
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL.row
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** 활성 공고 mapping과 normalization 후보·실패 증거의 DB 저장만 담당한다. */
@Repository
class BidNoticeBaseAmountNormalizationEvidencePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeBaseAmountNormalizationEvidencePort {
    private val jsonMapper = JsonMapper.builder().build()

    /** 공고번호·차수 집합을 활성 공고 ID와 종료 시각에 대응시킨다. */
    override fun findNotices(
        keys: Collection<BidNoticeBaseAmountNoticeKey>,
    ): Map<BidNoticeBaseAmountNoticeKey, BidNoticeBaseAmountNotice> {
        val distinctKeys = keys.distinct()
        if (distinctKeys.isEmpty()) return emptyMap()
        val rows = distinctKeys.map { row(it.bidNtceNo, it.bidNtceOrd) }
        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_END_DATE)
            .from(BID_NOTICES)
            .where(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(rows))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch { record ->
                val key =
                    BidNoticeBaseAmountNoticeKey(
                        bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다."),
                        bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다."),
                    )
                key to
                    BidNoticeBaseAmountNotice(
                        id = required(record[BID_NOTICES.ID], "저장된 공고 ID가 없습니다."),
                        key = key,
                        bidEndDate = record[BID_NOTICES.BID_END_DATE],
                    )
            }.toMap()
    }

    /** 단건 target ID에 대응하는 활성 공고를 조회한다. */
    override fun findNotice(bidNoticeId: Long): BidNoticeBaseAmountNotice? =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD, BID_NOTICES.BID_END_DATE)
            .from(BID_NOTICES)
            .where(BID_NOTICES.ID.eq(bidNoticeId))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetchOne { record ->
                val key =
                    BidNoticeBaseAmountNoticeKey(
                        bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "단건 재확인 대상 공고번호가 없습니다."),
                        bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "단건 재확인 대상 공고차수가 없습니다."),
                    )
                BidNoticeBaseAmountNotice(
                    id = required(record[BID_NOTICES.ID], "단건 재확인 대상 공고 ID가 없습니다."),
                    key = key,
                    bidEndDate = record[BID_NOTICES.BID_END_DATE],
                )
            }

    /** 미정의 A 금액 필드를 검토 후보로 멱등 저장하고 최초 발견만 기록한다. */
    override fun saveCandidates(command: BidNoticeBaseAmountNormalizeCommand) {
        command.candidates.forEach { candidate ->
            val inserted =
                dsl
                    .insertInto(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_AMOUNT_FIELD, candidate.sourceAmountField)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.REVIEW_STATUS, REVIEW_NEEDED)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_SEEN_AT, candidate.firstSeenAt)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_DETECTED_SOURCE_OPERATION, command.sourceOperation.name)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_DETECTED_SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.FIRST_DETECTED_ITEM_INDEX, candidate.itemIndex)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.CREATED_AT, command.normalizedAt)
                    .set(BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.UPDATED_AT, command.normalizedAt)
                    .onConflict(
                        BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.SOURCE_AMOUNT_FIELD,
                        BID_NOTICE_A_VALUE_COMPONENT_DEFINITIONS.EFFECTIVE_FROM,
                    ).doNothing()
                    .execute()
            if (inserted > 0) {
                AppLog.warn(
                    log,
                    "A_VALUE_COMPONENT_DEFINITION_REVIEW_NEEDED",
                    "검토가 필요한 새 A 구성항목 후보를 발견했습니다. " +
                        "sourcePayloadId=${command.sourcePayloadId}, sourceOperation=${command.sourceOperation}, " +
                        "itemIndex=${candidate.itemIndex}, sourceAmountField=${candidate.sourceAmountField}",
                )
            }
        }
    }

    /** item 실패와 원문 조각을 멱등 저장하고 단건 영향 건수를 검산한다. */
    override fun saveFailures(
        command: BidNoticeBaseAmountNormalizeCommand,
        failures: List<BidNoticeBaseAmountNormalizeFailure>,
    ) {
        failures.forEach { failure ->
            val affected =
                dsl
                    .insertInto(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID, command.sourcePayloadId)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX, failure.itemIndex)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.BID_NTCE_NO, failure.bidNtceNo)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.BID_NTCE_ORD, failure.bidNtceOrd)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.TARGET_BID_NOTICE_ID, command.targetBidNoticeId)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, failure.errorCode)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, failure.errorField)
                    .set(
                        BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE,
                        failure.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH),
                    ).set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(failure.rawItemJson.toJsonbString()))
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLVED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.CREATED_AT, command.normalizedAt)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.UPDATED_AT, command.normalizedAt)
                    .onConflict(
                        BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.SOURCE_PAYLOAD_ID,
                        BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ITEM_INDEX,
                    ).doUpdate()
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_CODE, failure.errorCode)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_FIELD, failure.errorField)
                    .set(
                        BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.ERROR_MESSAGE,
                        failure.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH),
                    ).set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(failure.rawItemJson.toJsonbString()))
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.RESOLVED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_BASE_AMOUNT_SOURCE_PAYLOAD_FAILURES.UPDATED_AT, command.normalizedAt)
                    .execute()
            if (affected != 1) {
                persistenceError(
                    "기초금액 item 실패를 저장할 수 없습니다. sourcePayloadId=${command.sourcePayloadId}, " +
                        "itemIndex=${failure.itemIndex}, affected=$affected",
                )
            }
        }
    }

    /** 실패 원문을 PostgreSQL JSONB 문자열로 변환한다. */
    private fun JsonNode.toJsonbString(): String =
        try {
            jsonMapper.writeValueAsString(this)
        } catch (exception: JacksonException) {
            persistenceError("기초금액 JSON을 저장 형식으로 변환할 수 없습니다.")
        }

    /** persistence mapping에 필수인 값을 검증한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** persistence 불변식 위반을 내부 오류 계약으로 통일한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        private val log = LoggerFactory.getLogger(BidNoticeBaseAmountNormalizationEvidencePersistenceAdapter::class.java)
        private const val REVIEW_NEEDED = "NEEDS_REVIEW"
        private const val RESOLUTION_OPEN = "OPEN"
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
