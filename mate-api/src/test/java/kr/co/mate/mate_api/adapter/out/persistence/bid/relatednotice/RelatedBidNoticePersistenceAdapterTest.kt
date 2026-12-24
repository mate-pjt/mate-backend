package kr.co.mate.mate_api.adapter.out.persistence.bid.relatednotice

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeCandidateQueryPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeMatchCriterion
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsPort
import kr.co.mate.mate_api.application.port.out.bid.relatednotice.RelatedBidNoticeSourceFactsQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class RelatedBidNoticePersistenceAdapterTest {
    @Autowired
    private lateinit var sourceFactsPort: RelatedBidNoticeSourceFactsPort

    @Autowired
    private lateinit var candidateQueryPort: RelatedBidNoticeCandidateQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    @DisplayName("source facts는 final publication code를 참조 상태와 무관하게 보존하고 구매품목은 선택 분류로 제한한다")
    fun sourceFacts_readsFinalPublicationAndSelectedPurchaseItemScope() {
        val sourceId = insertNotice("MAT127-SOURCE-FACT", BidType.SERVICE)
        publishIndustries(
            sourceId,
            listOf(
                PublishedIndustry("DIRECT", "직접 업종", "UNMAPPED", true, false),
                PublishedIndustry("ALLOWED", "대체 허용 업종", "UNMAPPED", true, false),
                PublishedIndustry("SNAPSHOT", "수집 당시 포함 업종", "LEGACY_COMPATIBLE", false, true),
            ),
        )
        insertPurchaseItem(sourceId, BidType.SERVICE, "1", 1, detailed = "DETAIL-1", classification = "ITEM-1")
        insertPurchaseItem(sourceId, BidType.SERVICE, "2", 1, detailed = "DETAIL-2", classification = "ITEM-2")

        val state = sourceFactsPort.findState(sourceId)
        val facts = sourceFactsPort.findMatchFacts(RelatedBidNoticeSourceFactsQuery(sourceId, BidType.SERVICE, "2"))

        assertThat(state?.bidType).isEqualTo(BidType.SERVICE)
        assertThat(state?.status).isEqualTo(BidNoticeStatus.NORMAL)
        assertThat(facts.industryCodes).containsExactlyInAnyOrder("DIRECT", "ALLOWED", "SNAPSHOT")
        val purchaseItem = facts.purchaseItems.single()
        assertThat(purchaseItem.detailedItemNo).isEqualTo("DETAIL-2")
        assertThat(purchaseItem.itemClassificationNo).isEqualTo("ITEM-2")
    }

    @Test
    @DisplayName("업종 후보는 notice-wide null 분류로 중복 제거되고 같은 업무 유형의 active target만 반환한다")
    fun industryCandidates_useNoticeWideIdentityAndActiveTargetPolicy() {
        val sourceId = insertNotice("MAT127-IND-SOURCE", BidType.SERVICE)
        val activeId =
            insertNotice(
                "MAT127-IND-ACTIVE",
                BidType.SERVICE,
                publishedAt = NOW.minusHours(1),
                estimatedPrice = 100L,
                vatAmount = 10L,
            )
        val cancelledId =
            insertNotice(
                "MAT127-IND-CANCEL",
                BidType.SERVICE,
                status = BidNoticeStatus.CANCELLED,
                publishedAt = NOW,
            )
        val otherTypeId = insertNotice("MAT127-IND-GOODS", BidType.GOODS, publishedAt = NOW.plusHours(1))
        listOf(sourceId, activeId, cancelledId, otherTypeId).forEach { noticeId ->
            publishIndustries(
                noticeId,
                listOf(
                    PublishedIndustry("SHARED", "공통 업종", "LEGACY_COMPATIBLE", false, true),
                    PublishedIndustry("SECOND", "두 번째 일치 업종", "UNMAPPED", true, false),
                ),
            )
        }
        insertResult(activeId, "10")
        publishParticipationRegion(activeId, "HAS_ROWS", "경기도")

        val result =
            candidateQueryPort.findSlice(
                candidateQuery(
                    sourceId,
                    BidType.SERVICE,
                    RelatedBidNoticeMatchCriterion.Industry(setOf("SHARED", "SECOND")),
                ),
            )

        assertThat(result.hasNext).isFalse()
        val item = result.items.single()
        assertThat(item.bidNoticeId).isEqualTo(activeId)
        assertThat(item.bidClsfcNo).isNull()
        assertThat(item.knownClassificationCount).isEqualTo(1)
        assertThat(item.participationRegionDisplayName).isEqualTo("경기도")
        assertThat(item.estimatedPrice).isEqualTo(100L)
        assertThat(item.vatAmount).isEqualTo(10L)
    }

    @Test
    @DisplayName("관련 공고는 마감일이 없으면 개찰 전인 공고만 남긴다")
    fun industryCandidates_withoutDeadline_useOpenDate() {
        fun insertWithoutDeadline(
            key: String,
            openAt: OffsetDateTime?,
        ) = insertNotice(key, BidType.SERVICE, bidEndAt = null).also {
            jdbc.update("UPDATE bid_notices SET open_date = ? WHERE id = ?", openAt, it)
        }
        val sourceId = insertNotice("OPEN-SOURCE", BidType.SERVICE)
        val openedId = insertWithoutDeadline("OPEN-PAST", NOW.minusHours(1))
        val opensNowId = insertWithoutDeadline("OPEN-NOW", NOW)
        val opensLaterId = insertWithoutDeadline("OPEN-LATER", NOW.plusHours(1))
        val withoutDatesId = insertWithoutDeadline("OPEN-NONE", null)
        listOf(sourceId, openedId, opensNowId, opensLaterId, withoutDatesId).forEach { noticeId ->
            publishIndustries(noticeId, listOf(PublishedIndustry("SHARED", "공통 업종", "LEGACY_COMPATIBLE", false, true)))
        }

        val result =
            candidateQueryPort.findSlice(
                candidateQuery(sourceId, BidType.SERVICE, RelatedBidNoticeMatchCriterion.Industry(setOf("SHARED"))),
            )

        assertThat(result.items.map { it.bidNoticeId }).containsExactlyInAnyOrder(opensLaterId, withoutDatesId)
    }

    @Test
    @DisplayName("관련 공고는 공개된 정정이나 취소된 새 차수가 있는 옛 차수를 빼고 공개 전 정정의 옛 차수는 남긴다")
    fun industryCandidates_excludeSupersededRounds() {
        val sourceId = insertNotice("ROUND-SOURCE", BidType.SERVICE)
        val correctedOldId = insertNotice("ROUND-CORRECTED", BidType.SERVICE)
        val correctedNewId = insertNotice("ROUND-CORRECTED", BidType.SERVICE, status = BidNoticeStatus.MODIFIED, order = "001")
        val cancelledOldId = insertNotice("ROUND-CANCELLED", BidType.SERVICE)
        insertNotice("ROUND-CANCELLED", BidType.SERVICE, status = BidNoticeStatus.CANCELLED, userPublished = false, order = "001")
        val waitingOldId = insertNotice("ROUND-WAITING", BidType.SERVICE)
        insertNotice("ROUND-WAITING", BidType.SERVICE, status = BidNoticeStatus.MODIFIED, userPublished = false, order = "001")
        listOf(sourceId, correctedOldId, correctedNewId, cancelledOldId, waitingOldId).forEach { noticeId ->
            publishIndustries(noticeId, listOf(PublishedIndustry("SHARED", "공통 업종", "LEGACY_COMPATIBLE", false, true)))
        }

        val result =
            candidateQueryPort.findSlice(
                candidateQuery(sourceId, BidType.SERVICE, RelatedBidNoticeMatchCriterion.Industry(setOf("SHARED"))),
            )

        assertThat(result.items.map { it.bidNoticeId }).containsExactlyInAnyOrder(correctedNewId, waitingOldId)
    }

    @Test
    @DisplayName("품목 후보는 실제 matching row의 canonical 분류로 dedupe하고 게시일·ID 순서로 size+1 Slice를 만든다")
    fun itemCandidates_dedupeCanonicalClassificationAndReturnStableSlice() {
        val sourceId = insertNotice("MAT127-ITEM-SOURCE", BidType.GOODS)
        val olderId =
            insertNotice(
                "MAT127-ITEM-OLDER",
                BidType.GOODS,
                publishedAt = NOW.minusHours(2),
                estimatedPrice = 9_999L,
            )
        val newerId =
            insertNotice(
                "MAT127-ITEM-NEWER",
                BidType.GOODS,
                publishedAt = NOW.minusHours(1),
                estimatedPrice = null,
            )
        val endedId = insertNotice("MAT127-ITEM-ENDED", BidType.GOODS, bidEndAt = NOW, publishedAt = NOW.plusHours(2))
        val deletedId =
            insertNotice(
                "MAT127-ITEM-DELETED",
                BidType.GOODS,
                publishedAt = NOW.plusHours(3),
                deletedAt = NOW.minusMinutes(1),
            )
        val unpublishedId =
            insertNotice(
                "MAT185-ITEM-UNPUB",
                BidType.GOODS,
                publishedAt = NOW.plusHours(4),
                userPublished = false,
            )
        val unrelatedId = insertNotice("MAT127-ITEM-OTHER", BidType.GOODS)
        insertPurchaseItem(olderId, BidType.GOODS, "10", 1, detailed = "EXACT")
        insertPurchaseItem(olderId, BidType.GOODS, "2", 1, detailed = "EXACT")
        insertPurchaseItem(newerId, BidType.GOODS, "1", 1, detailed = "EXACT")
        insertPurchaseItem(newerId, BidType.GOODS, "3", 1, detailed = "EXACT-SIMILAR")
        insertPurchaseItem(endedId, BidType.GOODS, "1", 1, detailed = "EXACT")
        insertPurchaseItem(deletedId, BidType.GOODS, "1", 1, detailed = "EXACT")
        insertPurchaseItem(unpublishedId, BidType.GOODS, "1", 1, detailed = "EXACT")
        insertResult(unrelatedId, "01")
        publishParticipationRegion(olderId, "NO_ROWS")

        val first =
            candidateQueryPort.findSlice(
                candidateQuery(
                    sourceId,
                    BidType.GOODS,
                    RelatedBidNoticeMatchCriterion.DetailedItem(setOf("EXACT")),
                    page = 0,
                    size = 1,
                ),
            )
        val second =
            candidateQueryPort.findSlice(
                candidateQuery(
                    sourceId,
                    BidType.GOODS,
                    RelatedBidNoticeMatchCriterion.DetailedItem(setOf("EXACT")),
                    page = 1,
                    size = 1,
                ),
            )

        assertThat(first.items.map { it.bidNoticeId }).containsExactly(newerId)
        assertThat(first.items.single().bidClsfcNo).isEqualTo("1")
        assertThat(first.hasNext).isTrue()
        assertThat(second.items.map { it.bidNoticeId }).containsExactly(olderId)
        assertThat(second.items.single().bidClsfcNo).isEqualTo("2")
        assertThat(second.items.single().knownClassificationCount).isEqualTo(2)
        assertThat(second.items.single().participationRegionDisplayName).isEqualTo("지역 제한 없음")
        assertThat(second.hasNext).isFalse()
    }

    @Test
    @DisplayName("물품분류번호 후보는 exact match target을 한 번만 반환하고 실제 일치 canonical 분류를 고른다")
    fun itemClassificationCandidates_exactMatchDedupeAndUseCanonicalIdentity() {
        val sourceId = insertNotice("MAT127-CLS-SOURCE", BidType.GOODS)
        val exactId = insertNotice("MAT127-CLS-EXACT", BidType.GOODS)
        val similarId = insertNotice("MAT127-CLS-SIMILAR", BidType.GOODS)
        insertPurchaseItem(exactId, BidType.GOODS, "10", 1, classification = "ITEM-EXACT")
        insertPurchaseItem(exactId, BidType.GOODS, "2", 1, classification = "ITEM-EXACT")
        insertPurchaseItem(similarId, BidType.GOODS, "1", 1, classification = "ITEM-EXACT-OTHER")

        val result =
            candidateQueryPort.findSlice(
                candidateQuery(
                    sourceId,
                    BidType.GOODS,
                    RelatedBidNoticeMatchCriterion.ItemClassification(setOf("ITEM-EXACT")),
                ),
            )

        assertThat(result.hasNext).isFalse()
        val item = result.items.single()
        assertThat(item.bidNoticeId).isEqualTo(exactId)
        assertThat(item.bidClsfcNo).isEqualTo("2")
        assertThat(item.knownClassificationCount).isEqualTo(2)
    }

    @Test
    @DisplayName("V77 exact lookup index는 활성 non-null 구매품목만 포함하는 partial predicate를 가진다")
    fun purchaseItemExactIndexes_haveApprovedPartialPredicates() {
        val detailed = indexDefinition("idx_bn_purchase_item_detailed_related")
        val classification = indexDefinition("idx_bn_purchase_item_classification_related")

        assertThat(detailed.lowercase())
            .contains("detailed_item_no, bid_notice_id, bid_clsfc_no", "deleted_at is null", "detailed_item_no is not null")
        assertThat(classification.lowercase())
            .contains("item_classification_no, bid_notice_id, bid_clsfc_no", "deleted_at is null", "item_classification_no is not null")
    }

    private fun candidateQuery(
        sourceId: Long,
        bidType: BidType,
        criterion: RelatedBidNoticeMatchCriterion,
        page: Int = 0,
        size: Int = 20,
    ) = RelatedBidNoticeCandidateQuery(sourceId, bidType, criterion, NOW, page, size)

    private fun insertNotice(
        key: String,
        bidType: BidType,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        bidEndAt: OffsetDateTime? = NOW.plusDays(1),
        publishedAt: OffsetDateTime? = NOW.minusDays(1),
        estimatedPrice: Long? = null,
        vatAmount: Long? = null,
        deletedAt: OffsetDateTime? = null,
        userPublished: Boolean = deletedAt == null,
        order: String = "000",
    ): Long {
        val bidNoticeId =
            id(
                """
                INSERT INTO bid_notices (
                    bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status,
                    bid_end_date, notice_published_at, estimated_price, vat_amount, deleted_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                key,
                order,
                "$key 공고",
                bidType.name,
                status.name,
                bidEndAt,
                publishedAt,
                estimatedPrice,
                vatAmount,
                deletedAt,
            )
        if (userPublished) {
            jdbc.update(
                "INSERT INTO bid_notice_user_publications (bid_notice_id, published_at) VALUES (?, ?)",
                bidNoticeId,
                NOW.minusDays(2),
            )
        }
        return bidNoticeId
    }

    private fun publishParticipationRegion(
        bidNoticeId: Long,
        outcome: String,
        regionName: String? = null,
    ) {
        val runId = insertRun("region-$bidNoticeId")
        jdbc.update(
            """
            INSERT INTO bid_notice_participation_region_publications (
                bid_notice_id, outcome, collection_run_id, published_at
            ) VALUES (?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            outcome,
            runId,
            NOW,
        )
        if (regionName == null) return
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, collection_run_id, collection_operation,
                    status, page_no, item_count, succeeded_item_count, failed_item_count, processed_at
                ) VALUES ('PARTICIPATION_REGION', ?, ?, 'PARTICIPATION_REGION',
                    'PROCESSED', 1, 1, 1, 0, ?)
                RETURNING id
                """.trimIndent(),
                "region-$bidNoticeId",
                runId,
                NOW,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_participation_region_source_payloads (
                    processing_job_id, source, operation, request_key, request_params, payload_json,
                    fetched_at, item_count, collection_run_id, collection_operation, request_scope
                ) VALUES (?, 'NARA', 'region-test', ?, '{}'::jsonb, '{}'::jsonb,
                    ?, 1, ?, 'PARTICIPATION_REGION', 'BID_NOTICE')
                RETURNING id
                """.trimIndent(),
                jobId,
                "region-$bidNoticeId",
                NOW,
                runId,
            )
        jdbc.update(
            """
            INSERT INTO bid_notice_participation_region_current_items (
                bid_notice_id, source_payload_id, raw_region_name, normalized_region_name,
                mapping_status, limit_sequence_no, display_order
            ) VALUES (?, ?, ?, ?, 'MATCHED_EXACT', 1, 1)
            """.trimIndent(),
            bidNoticeId,
            payloadId,
            regionName,
            regionName,
        )
    }

    private fun insertResult(
        bidNoticeId: Long,
        bidClsfcNo: String,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_results (
                bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_open_at, actual_open_at
            ) VALUES (?, ?, '000', 'OPENED', ?, ?)
            """.trimIndent(),
            bidNoticeId,
            bidClsfcNo,
            NOW,
            NOW,
        )
    }

    private fun insertPurchaseItem(
        bidNoticeId: Long,
        bidType: BidType,
        bidClsfcNo: String,
        sequence: Int,
        detailed: String? = null,
        classification: String? = null,
    ) {
        val key = "purchase-$bidNoticeId-$bidClsfcNo-$sequence"
        val runId = insertRun("$key-run")
        val targetId =
            id(
                """
                INSERT INTO bid_notice_purchase_item_collection_targets (
                    collection_run_id, bid_notice_id, business_type, direct_request_key,
                    outcome, resolved_at, apply_result
                ) VALUES (?, ?, ?, ?, 'SOURCE_RECEIVED', ?, 'APPLIED')
                RETURNING id
                """.trimIndent(),
                runId,
                bidNoticeId,
                bidType.name,
                "$key-target",
                NOW,
            )
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, collection_run_id, collection_operation, page_no,
                    status, query_type, business_type, item_count, succeeded_item_count,
                    failed_item_count, excluded_item_count, processing_attempt_count
                ) VALUES ('PURCHASE_ITEM', ?, ?, 'PURCHASE_ITEM', 1, 'PROCESSED',
                          'BID_NOTICE_NO', ?, 1, 1, 0, 0, 1)
                RETURNING id
                """.trimIndent(),
                "$key-job",
                runId,
                bidType.name,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_purchase_item_source_payloads (
                    processing_job_id, request_key, source, source_operation, collection_mode,
                    request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                    business_type, query_type, page_no, collection_target_id, target_page_count, item_count
                ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb,
                          '{}'::jsonb, ?, ?, 'PURCHASE_ITEM', ?, 'BID_NOTICE_NO', 1, ?, 1, 1)
                RETURNING id
                """.trimIndent(),
                jobId,
                "$key-payload",
                NOW,
                runId,
                bidType.name,
                targetId,
            )
        jdbc.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_items (
                bid_notice_id, bid_clsfc_no, product_sequence_no, item_classification_no,
                detailed_item_no, last_source_payload_id, last_target_id
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            bidClsfcNo,
            sequence,
            classification,
            detailed,
            payloadId,
            targetId,
        )
    }

    private fun publishIndustries(
        bidNoticeId: Long,
        industries: List<PublishedIndustry>,
    ) {
        val runId = insertRun("license-$bidNoticeId-run")
        val requestKey = "license-$bidNoticeId"
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs (
                    payload_type, request_key, status, processing_attempt_count,
                    collection_run_id, collection_operation, item_count,
                    succeeded_item_count, failed_item_count, excluded_item_count
                ) VALUES ('LICENSE_LIMIT', ?, 'PROCESSED', 1, ?, 'LICENSE_LIMIT', 1, 1, 0, 0)
                RETURNING id
                """.trimIndent(),
                requestKey,
                runId,
            )
        val noticeKey = jdbc.queryForMap("SELECT bid_ntce_no, bid_ntce_ord FROM bid_notices WHERE id = ?", bidNoticeId)
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_license_limit_source_payloads (
                    processing_job_id, source, operation, request_key, request_params, payload_json,
                    fetched_at, item_count, raw_bid_ntce_no, raw_bid_ntce_ord,
                    request_scope, collection_run_id, collection_operation
                ) VALUES (?, 'NARA', 'getBidPblancListInfoLicenseLimit', ?, '{}'::jsonb, '{}'::jsonb,
                          ?, 1, ?, ?, 'BID_NOTICE', ?, 'LICENSE_LIMIT')
                RETURNING id
                """.trimIndent(),
                jobId,
                requestKey,
                NOW,
                noticeKey.getValue("bid_ntce_no"),
                noticeKey.getValue("bid_ntce_ord"),
                runId,
            )
        jdbc.update(
            """
            INSERT INTO bid_notice_license_limit_publications (
                bid_notice_id, outcome, collection_run_id, source_payload_id, published_at
            ) VALUES (?, 'HAS_ROWS', ?, ?, ?)
            """.trimIndent(),
            bidNoticeId,
            runId,
            payloadId,
            NOW,
        )
        industries.forEachIndexed { index, industry ->
            jdbc.update(
                """
                INSERT INTO bid_notice_license_limit_current_industries (
                    bid_notice_id, industry_key, industry_code, industry_name, mapped_to_master,
                    reference_status, from_notice_api, from_industry_master, display_order
                ) VALUES (?, ?, ?, ?, FALSE, ?, ?, ?, ?)
                """.trimIndent(),
                bidNoticeId,
                "code:${industry.code}",
                industry.code,
                industry.name,
                industry.referenceStatus,
                industry.fromNoticeApi,
                industry.fromIndustryMaster,
                index + 1,
            )
        }
    }

    private fun insertRun(key: String): Long =
        id(
            """
            INSERT INTO nara_collection_runs (
                collection_run_key, collection_mode, window_start, window_end, status, started_at
            ) VALUES (?, 'INCREMENTAL', ?, ?, 'COMPLETED', ?)
            RETURNING id
            """.trimIndent(),
            key,
            NOW.minusHours(1),
            NOW,
            NOW.minusHours(1),
        )

    private fun indexDefinition(indexName: String): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() AND indexname = ?",
                String::class.java,
                indexName,
            ),
        )

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class PublishedIndustry(
        val code: String,
        val name: String,
        val referenceStatus: String,
        val fromNoticeApi: Boolean,
        val fromIndustryMaster: Boolean,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T10:00:00+09:00")
    }
}
