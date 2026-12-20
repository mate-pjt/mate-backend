package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReplacement
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimit
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL.row
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 공고 목록 source version에 결합된 시공능력 제한 current 목록을 jOOQ로 전체 교체한다. */
@Repository
class BidNoticeConstructionCapabilityLimitPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeConstructionCapabilityLimitPersistencePort {
    /** 공고를 key 순으로 잠근 뒤 이전 current를 닫고 준비된 전체 목록을 batch 저장한다. */
    override fun replaceAll(
        sourcePayloadId: Long,
        processedAt: OffsetDateTime,
        replacements: List<BidNoticeConstructionCapabilityLimitReplacement>,
    ) {
        if (replacements.isEmpty()) return
        validate(sourcePayloadId, replacements)

        // 증분 수집은 한 페이지에 공고를 최대 999건 담는다. 잠금·IN 조건 크기를 묶음마다 제한하려고 나눠 반영하고,
        // 같은 트랜잭션 안이라 한 묶음이 실패하면 페이지 전체가 함께 롤백된다.
        replacements
            .sortedWith(compareBy({ it.noticeKey.bidNtceNo }, { it.noticeKey.bidNtceOrd }))
            .chunked(MAX_NOTICE_COUNT)
            .forEach { chunk -> replaceChunk(sourcePayloadId, processedAt, chunk) }
    }

    private fun replaceChunk(
        sourcePayloadId: Long,
        processedAt: OffsetDateTime,
        sorted: List<BidNoticeConstructionCapabilityLimitReplacement>,
    ) {
        val notices = lockActiveNotices(sorted)
        val noticeIdByKey =
            notices.associate { notice ->
                BidNoticeSourceKey(
                    required(notice[BID_NOTICES.BID_NTCE_NO], "시공능력 제한 대상 공고번호가 없습니다."),
                    required(notice[BID_NOTICES.BID_NTCE_ORD], "시공능력 제한 대상 공고차수가 없습니다."),
                ) to required(notice[BID_NOTICES.ID], "시공능력 제한 대상 공고 ID가 없습니다.")
            }
        if (noticeIdByKey.size != sorted.size) {
            persistenceError(
                "시공능력 제한 교체 대상 활성 공고를 모두 찾을 수 없습니다. " +
                    "targetCount=${sorted.size}, foundCount=${noticeIdByKey.size}",
            )
        }

        val noticeIds = noticeIdByKey.values.toList()
        dsl
            .update(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS)
            .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.UPDATED_AT, processedAt)
            .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.DELETED_AT, processedAt)
            .where(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.BID_NOTICE_ID.`in`(noticeIds))
            .and(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.DELETED_AT.isNull)
            .execute()

        val inserts =
            sorted.flatMap { replacement ->
                val noticeId = noticeIdByKey[replacement.noticeKey] ?: persistenceError("시공능력 제한 대상 공고 ID 매핑이 없습니다.")
                replacement.limits
                    .sortedWith(compareBy({ it.groupNo }, { it.sequenceNo }))
                    .map { limit -> insertQuery(sourcePayloadId, noticeId, replacement.sourceNoticeItemIndex, limit, processedAt) }
            }
        if (inserts.isEmpty()) return
        val results = dsl.batch(inserts).execute()
        if (results.size != inserts.size || results.any { it != 1 }) {
            persistenceError("시공능력 제한 batch 저장 건수가 올바르지 않습니다. expected=${inserts.size}")
        }
    }

    private fun lockActiveNotices(replacements: List<BidNoticeConstructionCapabilityLimitReplacement>) =
        dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICES)
            .where(
                row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(
                    replacements.map { row(it.noticeKey.bidNtceNo, it.noticeKey.bidNtceOrd) },
                ),
            ).and(BID_NOTICES.DELETED_AT.isNull)
            .orderBy(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .forUpdate()
            .fetch()

    private fun insertQuery(
        sourcePayloadId: Long,
        bidNoticeId: Long,
        sourceNoticeItemIndex: Int,
        limit: BidNoticeConstructionCapabilityLimit,
        processedAt: OffsetDateTime,
    ) = dsl
        .insertInto(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.SOURCE_PAYLOAD_ID, sourcePayloadId)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.BID_NOTICE_ID, bidNoticeId)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.SOURCE_NOTICE_ITEM_INDEX, sourceNoticeItemIndex)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.GROUP_NO, limit.groupNo)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.SEQUENCE_NO, limit.sequenceNo)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_ENTRY, limit.rawEntry)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_INDUSTRY_NAME, limit.rawIndustryName)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.RAW_INDUSTRY_CODE, limit.rawIndustryCode)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.REQUIRED_AMOUNT_KRW, limit.requiredAmountKrw.toBigIntegerExact())
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.MAPPING_STATUS, limit.mappingStatus.name)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.MATCHED_INDUSTRY_ID, limit.matchedIndustry?.id)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.INDUSTRY_REFERENCE_MAPPING_ID, limit.industryReferenceMappingId)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.CREATED_AT, processedAt)
        .set(BID_NOTICE_CONSTRUCTION_CAPABILITY_LIMITS.UPDATED_AT, processedAt)

    private fun validate(
        sourcePayloadId: Long,
        replacements: List<BidNoticeConstructionCapabilityLimitReplacement>,
    ) {
        if (sourcePayloadId <= 0L) persistenceError("시공능력 제한 교체 command가 올바르지 않습니다.")
        if (replacements.map { it.noticeKey }.distinct().size != replacements.size) {
            persistenceError("시공능력 제한 교체 command에 중복 공고 key가 있습니다.")
        }
        replacements.forEach { replacement ->
            if (replacement.sourceNoticeItemIndex < 0 || replacement.limits.size > MAX_LIMIT_COUNT) {
                persistenceError("공고별 시공능력 제한 교체 범위가 올바르지 않습니다.")
            }
            val positions = replacement.limits.map { it.groupNo to it.sequenceNo }
            if (positions.distinct().size != positions.size || positions.any { (group, sequence) -> group <= 0 || sequence <= 0 }) {
                persistenceError("공고별 시공능력 제한 위치는 양수이며 유일해야 합니다.")
            }
            replacement.limits.forEach(::validateLimit)
        }
    }

    private fun validateLimit(limit: BidNoticeConstructionCapabilityLimit) {
        val invalidRawEntry = limit.rawEntry.isBlank() || limit.rawEntry.length > 1000
        val invalidName = limit.rawIndustryName.isBlank() || limit.rawIndustryName.length > 200
        val invalidCode = limit.rawIndustryCode.isBlank() || limit.rawIndustryCode.length > 20
        val invalidAmount =
            limit.requiredAmountKrw.signum() < 0 ||
                limit.requiredAmountKrw.stripTrailingZeros().scale() > 0 ||
                limit.requiredAmountKrw > BidNoticeConstructionCapabilityLimit.MAX_AMOUNT_KRW
        val invalidMapping = !limit.mappingStatus.matches(limit.matchedIndustry, limit.industryReferenceMappingId)
        val invalidSourceRelation = !limit.hasValidCurrentSourceRelation()
        if (invalidRawEntry || invalidName || invalidCode || invalidAmount || invalidMapping || invalidSourceRelation) {
            persistenceError("시공능력 제한 저장값이 올바르지 않습니다.")
        }
    }

    private fun <T> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_NOTICE_COUNT = 100
        const val MAX_LIMIT_COUNT = 100
    }
}
