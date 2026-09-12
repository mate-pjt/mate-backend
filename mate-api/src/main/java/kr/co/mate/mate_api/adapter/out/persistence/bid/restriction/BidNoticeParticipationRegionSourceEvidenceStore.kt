package kr.co.mate.mate_api.adapter.out.persistence.bid.restriction

import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.participationregion.command.BidNoticeParticipationRegionNormalizeItem
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest

/** 원문마다 정규화한 지역 집합을 최초 한 번 저장하며 다른 원문의 처리 순서로부터 보호한다. */
@Repository
class BidNoticeParticipationRegionSourceEvidenceStore(
    private val dsl: DSLContext,
) {
    private val jsonMapper = JsonMapper.builder().build()

    /**
     * 원문 row를 잠가 같은 원문의 정규화 집합 저장을 직렬화하고 최초 집합 또는 동일 재호출을 확인한다.
     * receipt는 정규화 기록일 뿐이며 성공 여부는 함께 commit되는 공통 Job 상태가 결정한다.
     *
     * @param command 원문 ID와 파싱 성공·실패 항목 전체 및 최초 정규화 기록 시각
     * @param items 실제 공고에 귀속된 정규화 항목과 해당 공고 ID. 빈 목록도 기록한다.
     * @param failedItemCount 파싱 또는 공고 귀속에 실패한 항목 수
     * @return 최초 저장이면 true, 처리 건수와 지역 집합이 같은 재호출이면 false
     * @throws MateException 원문이 없거나 기존 기록과 처리 건수·지역 집합이 다른 경우
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun storeIfAbsent(
        command: BidNoticeParticipationRegionNormalizeCommand,
        items: List<Pair<Long, BidNoticeParticipationRegionNormalizeItem>>,
        failedItemCount: Int,
    ): Boolean {
        val sourcePayloadId = command.sourcePayloadId
        val itemCount = command.itemCount
        val digest = resultDigest(command)
        val facts = items.map { (noticeId, item) -> item.toFact(noticeId) }.toSet()
        if (facts.groupBy { Triple(it.noticeId, it.sequence, it.rawName) }.any { it.value.size != 1 }) {
            inconsistent("같은 원문 지역 identity에 서로 다른 정규화 값이 있습니다.")
        }
        // 원문 잠금은 최초 receipt 생성 경쟁도 막으며 기존 global 행 쓰기와 같은 transaction에 참여한다.
        dsl
            .select(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID)
            .from(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS)
            .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
            .forUpdate()
            .fetchOne() ?: inconsistent("정규화 기록을 저장할 지역 원문이 없습니다.")
        val existing =
            dsl
                .selectFrom(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS)
                .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.SOURCE_PAYLOAD_ID.eq(sourcePayloadId))
                .fetchOne()
        if (existing != null) {
            if (existing.itemCount != itemCount ||
                existing.succeededItemCount != items.size ||
                existing.failedItemCount != failedItemCount ||
                existing.resultDigest != digest ||
                readItems(sourcePayloadId) != facts
            ) {
                inconsistent("같은 지역 원문의 정규화 기록이 기존 집합과 다릅니다.")
            }
            return false
        }

        // 빈 집합도 receipt가 있어 미기록과 구분되며 두 INSERT는 함께 commit되거나 rollback된다.
        dsl
            .insertInto(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.ITEM_COUNT, itemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.SUCCEEDED_ITEM_COUNT, items.size)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.FAILED_ITEM_COUNT, failedItemCount)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.RESULT_DIGEST, digest)
            .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_RECEIPTS.NORMALIZED_AT, command.normalizedAt)
            .execute()
        val inserts =
            facts.map { fact ->
                dsl
                    .insertInto(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.SOURCE_PAYLOAD_ID, sourcePayloadId)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.BID_NOTICE_ID, fact.noticeId)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.REGION_ID, fact.regionId)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.RAW_REGION_NAME, fact.rawName)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.NORMALIZED_REGION_NAME, fact.normalizedName)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.MAPPING_STATUS, fact.mappingStatus)
                    .set(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.LIMIT_SEQUENCE_NO, fact.sequence)
            }
        if (inserts.isNotEmpty()) dsl.batch(inserts).execute()
        return true
    }

    /** 재호출 시 순서·저장 시각에 영향을 받지 않고 저장된 지역 값 전체를 비교한다. */
    private fun readItems(sourcePayloadId: Long): Set<ItemFact> =
        dsl
            .selectFrom(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS)
            .where(BID_NOTICE_PARTICIPATION_REGION_SOURCE_ITEMS.SOURCE_PAYLOAD_ID.eq(sourcePayloadId))
            .fetch { row ->
                ItemFact(
                    requireNotNull(row.bidNoticeId),
                    row.regionId,
                    requireNotNull(row.rawRegionName),
                    row.normalizedRegionName,
                    requireNotNull(row.mappingStatus),
                    row.limitSequenceNo,
                )
            }.toSet()

    private fun BidNoticeParticipationRegionNormalizeItem.toFact(noticeId: Long): ItemFact =
        ItemFact(noticeId, regionId, rawRegionName, normalizedRegionName, mappingStatus.name, limitSequenceNo)

    /** 시각과 목록 순서는 제외하고 항목 위치·정상화 값·실패 내용 전체를 길이가 보존되는 JSON 배열로 해시한다. */
    private fun resultDigest(command: BidNoticeParticipationRegionNormalizeCommand): String {
        val parsed =
            command.parsedItems.sortedBy { it.itemIndex }.map {
                listOf(
                    it.itemIndex,
                    it.bidNtceNo,
                    it.bidNtceOrd,
                    it.sourceItemKey,
                    it.limitSequenceNo,
                    it.rawRegionName,
                    it.normalizedRegionName,
                    it.regionId,
                    it.mappingStatus.name,
                    canonicalJson(it.rawItemJson),
                )
            }
        val failures =
            command.itemFailures.sortedBy { it.itemIndex }.map {
                listOf(
                    it.itemIndex,
                    it.sourceItemKey,
                    it.bidNtceNo,
                    it.bidNtceOrd,
                    it.rawRegionName,
                    it.errorCode,
                    it.errorField,
                    it.errorMessage,
                    canonicalJson(it.rawItemJson),
                )
            }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(jsonMapper.writeValueAsBytes(listOf(parsed, failures)))
            .joinToString("") { "%02x".format(it) }
    }

    /** JSON 객체 key 순서만 정렬해 같은 실패 원문의 직렬화 순서 차이를 의미 변경으로 보지 않는다. */
    private fun canonicalJson(node: JsonNode): String =
        when {
            node.isObject ->
                node.properties().sortedBy { it.key }.joinToString(",", "{", "}") {
                    jsonMapper.writeValueAsString(it.key) + ":" + canonicalJson(it.value)
                }
            node.isArray -> node.joinToString(",", "[", "]") { canonicalJson(it) }
            else -> node.toString()
        }

    private fun inconsistent(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class ItemFact(
        val noticeId: Long,
        val regionId: Long?,
        val rawName: String,
        val normalizedName: String?,
        val mappingStatus: String,
        val sequence: Int?,
    )
}
