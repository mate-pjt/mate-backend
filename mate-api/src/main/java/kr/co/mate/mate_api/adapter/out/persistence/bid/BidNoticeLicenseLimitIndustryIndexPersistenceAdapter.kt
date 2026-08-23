package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitIndustryIndexResult
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 공식 current 최종 업종 중 ACTIVE master만 legacy 업종 검색 색인으로 동기화한다. */
@Repository
class BidNoticeLicenseLimitIndustryIndexPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeLicenseLimitIndustryIndexPort {
    override fun synchronize(command: BidNoticeLicenseLimitDerivedDataSyncCommand): BidNoticeLicenseLimitIndustryIndexResult {
        val affectedBidNoticeIds =
            dsl
                .selectDistinct(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID)
                .from(BID_NOTICE_LICENSE_LIMIT_GROUPS)
                .where(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID.eq(command.sourcePayloadId))
                .and(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT.isNull)
                .fetch(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID)
                .filterNotNull()
                .toSet()
        return synchronize(BidNoticeLicenseLimitIndustryIndexSyncCommand(affectedBidNoticeIds, command.synchronizedAt))
    }

    override fun synchronize(command: BidNoticeLicenseLimitIndustryIndexSyncCommand): BidNoticeLicenseLimitIndustryIndexResult {
        val affectedBidNoticeIds = command.bidNoticeIds
        if (affectedBidNoticeIds.isEmpty()) return BidNoticeLicenseLimitIndustryIndexResult(0, 0)

        val indexKeys = findCurrentActiveIndustryKeys(affectedBidNoticeIds)
        val existing =
            dsl
                .select(BID_NOTICE_INDUSTRIES.ID, BID_NOTICE_INDUSTRIES.BID_NOTICE_ID, BID_NOTICE_INDUSTRIES.INDUSTRY_ID)
                .from(BID_NOTICE_INDUSTRIES)
                .where(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID.`in`(affectedBidNoticeIds))
                .and(BID_NOTICE_INDUSTRIES.SOURCE_TYPE.eq(SOURCE_TYPE))
                .and(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull)
                .orderBy(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID.asc(), BID_NOTICE_INDUSTRIES.INDUSTRY_ID.asc())
                .forUpdate()
                .fetch { row ->
                    ExistingIndex(
                        id = row[BID_NOTICE_INDUSTRIES.ID]!!,
                        key = IndexKey(row[BID_NOTICE_INDUSTRIES.BID_NOTICE_ID]!!, row[BID_NOTICE_INDUSTRIES.INDUSTRY_ID]!!),
                    )
                }

        val existingKeys = existing.map(ExistingIndex::key).toSet()
        val deactivate = existing.filter { it.key !in indexKeys }.map { it.deactivate(command.synchronizedAt) }
        val upsert =
            indexKeys
                .filterNot(existingKeys::contains)
                .sortedWith(compareBy(IndexKey::bidNoticeId, IndexKey::industryId))
                .map { it.upsert(command.synchronizedAt) }
        executeExactlyOne(deactivate, "면허제한 업종 색인 비활성화")
        executeExactlyOne(upsert, "면허제한 업종 색인 저장")
        return BidNoticeLicenseLimitIndustryIndexResult(affectedBidNoticeIds.size, indexKeys.size)
    }

    private fun findCurrentActiveIndustryKeys(bidNoticeIds: Set<Long>): Set<IndexKey> =
        dsl
            .select(
                BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID,
                BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_ID,
            ).from(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES)
            .join(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS)
            .on(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.BID_NOTICE_ID.eq(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID))
            .where(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID.`in`(bidNoticeIds))
            .and(BID_NOTICE_LICENSE_LIMIT_PUBLICATIONS.OUTCOME.eq("HAS_ROWS"))
            .and(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.REFERENCE_STATUS.eq(ACTIVE))
            .and(BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_ID.isNotNull)
            .fetch { row ->
                IndexKey(
                    bidNoticeId = row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.BID_NOTICE_ID]!!,
                    industryId = row[BID_NOTICE_LICENSE_LIMIT_CURRENT_INDUSTRIES.INDUSTRY_ID]!!,
                )
            }.toSet()

    private fun ExistingIndex.deactivate(at: OffsetDateTime): Query =
        dsl
            .update(BID_NOTICE_INDUSTRIES)
            .set(BID_NOTICE_INDUSTRIES.DELETED_AT, at)
            .set(BID_NOTICE_INDUSTRIES.UPDATED_AT, at)
            .where(BID_NOTICE_INDUSTRIES.ID.eq(id))

    private fun IndexKey.upsert(at: OffsetDateTime): Query =
        dsl
            .insertInto(BID_NOTICE_INDUSTRIES)
            .set(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID, bidNoticeId)
            .set(BID_NOTICE_INDUSTRIES.INDUSTRY_ID, industryId)
            .set(BID_NOTICE_INDUSTRIES.IS_MAIN, false)
            .set(BID_NOTICE_INDUSTRIES.SOURCE_TYPE, SOURCE_TYPE)
            .set(BID_NOTICE_INDUSTRIES.CREATED_AT, at)
            .set(BID_NOTICE_INDUSTRIES.UPDATED_AT, at)
            .onConflict(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID, BID_NOTICE_INDUSTRIES.INDUSTRY_ID, BID_NOTICE_INDUSTRIES.SOURCE_TYPE)
            .where(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull)
            .doUpdate()
            .set(BID_NOTICE_INDUSTRIES.DELETED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_INDUSTRIES.UPDATED_AT, at)

    private fun executeExactlyOne(
        queries: List<Query>,
        operation: String,
    ) {
        if (queries.isEmpty()) return
        dsl
            .batch(queries)
            .execute()
            .firstOrNull { it != 1 }
            ?.let { persistenceError("$operation 결과가 올바르지 않습니다. affectedRows=$it") }
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class IndexKey(
        val bidNoticeId: Long,
        val industryId: Long,
    )

    private data class ExistingIndex(
        val id: Long,
        val key: IndexKey,
    )

    private companion object {
        private const val SOURCE_TYPE = "LICENSE_LIMIT"
        private const val ACTIVE = "ACTIVE"
    }
}
