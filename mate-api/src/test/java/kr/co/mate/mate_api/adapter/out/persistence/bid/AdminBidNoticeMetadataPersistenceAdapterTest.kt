package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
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
class AdminBidNoticeMetadataPersistenceAdapterTest {
    @Autowired
    private lateinit var factsPort: AdminBidNoticeFactsPort

    @Autowired
    private lateinit var displayFactsPort: BidNoticeDisplayFactsPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    @DisplayName("metadata facts는 active 공고만 반환하고 관련 facts가 없으면 nullable 상태를 보존한다")
    fun findByBidNoticeIds_activeAndDeletedNotices_returnsOnlyActiveNullableFacts() {
        val activeId = insertNotice("META-TEST-ACTIVE", deleted = false)
        val deletedId = insertNotice("META-TEST-DELETED", deleted = true)

        val facts = factsPort.findByBidNoticeIds(setOf(activeId, deletedId))
        val displayFacts = displayFactsPort.findDisplayFactsByBidNoticeIds(setOf(activeId, deletedId))

        assertThat(facts).containsOnlyKeys(activeId)
        assertThat(displayFacts).containsOnlyKeys(activeId)
        assertThat(displayFacts.getValue(activeId).participationRegionCollectionFacts.requestExists).isFalse()
        assertThat(facts.getValue(activeId).bidNoticeId).isEqualTo(activeId)
        assertThat(facts.getValue(activeId).userPublished).isFalse()
        assertThat(facts.getValue(activeId).latestCollectionRunId).isNull()
        assertThat(facts.getValue(activeId).latestCollectionRunStatus).isNull()
        assertThat(facts.getValue(activeId).lastCollectedAt).isNull()
        assertThat(facts.getValue(activeId).participationRegionStatus).isNull()
        assertThat(facts.getValue(activeId).licenseLimitStatus).isNull()
        assertThat(facts.getValue(activeId).baseAmountPublicationStatus).isNull()
        assertThat(facts.getValue(activeId).aValueAcquisitionStatus).isNull()
        assertThat(facts.getValue(activeId).purchaseItemState).isNull()
        assertThat(facts.getValue(activeId).bidResultState).isNull()

        jdbcTemplate.update(
            "INSERT INTO bid_notice_user_publications (bid_notice_id, published_at) VALUES (?, ?)",
            activeId,
            NOW,
        )

        assertThat(factsPort.findByBidNoticeIds(setOf(activeId)).getValue(activeId).userPublished).isTrue()
    }

    @Test
    @DisplayName("빈 공고 집합은 reader를 호출하지 않고 빈 facts를 반환한다")
    fun findByBidNoticeIds_emptySet_returnsEmptyMap() {
        assertThat(factsPort.findByBidNoticeIds(emptySet())).isEmpty()
    }

    @Test
    @DisplayName("populated facts는 최신 active run과 각 section의 최신 상태·source Job을 결합한다")
    fun findByBidNoticeIds_populatedFacts_selectsCurrentRunAndFeatureStates() {
        val noticeId = insertNotice("META-TEST-POPULATED", deleted = false)
        val oldRunId = insertCollectionRun("META-TEST-OLD-RUN")
        val currentRunId = insertCollectionRun("META-TEST-CURRENT-RUN")
        val deletedRunId = insertCollectionRun("META-TEST-DELETED-RUN")
        val oldPayloadId = insertCorePayload("META-TEST-OLD-PAYLOAD", oldRunId, "2026-08-14T08:00:00+09:00")
        val currentPayloadId = insertCorePayload("META-TEST-CURRENT-PAYLOAD", currentRunId, "2026-08-14T08:10:00+09:00")
        val deletedPayloadId = insertCorePayload("META-TEST-DELETED-PAYLOAD", deletedRunId, "2026-08-14T08:20:00+09:00")
        insertRunNotice(oldRunId, noticeId, oldPayloadId)
        insertRunNotice(currentRunId, noticeId, currentPayloadId)
        insertRunNotice(deletedRunId, noticeId, deletedPayloadId)
        jdbcTemplate.update("UPDATE nara_collection_run_notices SET deleted_at = ? WHERE collection_run_id = ?", NOW, deletedRunId)

        listOf("PARTICIPATION_REGION", "LICENSE_LIMIT").forEach { operation ->
            jdbcTemplate.update(
                "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status, updated_at) VALUES (?, ?, 'COMPLETED', ?)",
                currentRunId,
                operation,
                NOW,
            )
        }

        insertJob("META-TEST-CURRENT-LICENSE-JOB", currentRunId, "LICENSE_LIMIT", "LICENSE_LIMIT", "FAILED", 0, 0, 0)
        val regionJobId =
            insertJob(
                "META-TEST-CURRENT-PARTIAL-JOB",
                currentRunId,
                "PARTICIPATION_REGION",
                "PARTICIPATION_REGION",
                "PARTIALLY_PROCESSED",
                2,
                1,
                1,
            )
        insertJob(
            "META-TEST-IGNORED-OPERATION-JOB",
            currentRunId,
            "BASE_AMOUNT",
            "BASE_AMOUNT",
            "RECEIVED",
            0,
            0,
            0,
            businessType = "GOODS",
        )
        insertEnrichment(noticeId, "LICENSE_LIMIT", "FETCH_FAILED", NOW.plusMinutes(1), currentRunId)
        insertEnrichment(noticeId, "PARTICIPATION_REGION", "HAS_ROWS", NOW.plusMinutes(2), currentRunId)
        val regionId = jdbcTemplate.queryForObject("SELECT id FROM regions LIMIT 1", Long::class.java)!!
        val regionPayloadId = insertParticipationRegionPayload(regionJobId, currentRunId, "META-TEST-CURRENT-REGION-PAYLOAD")
        jdbcTemplate.update(
            "INSERT INTO bid_notice_participation_region_publications " +
                "(bid_notice_id, outcome, collection_run_id, published_at) VALUES (?, 'HAS_ROWS', ?, ?)",
            noticeId,
            currentRunId,
            NOW.plusMinutes(2),
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_participation_region_current_items " +
                "(bid_notice_id, region_id, source_payload_id, raw_region_name, normalized_region_name, " +
                "mapping_status, limit_sequence_no, display_order) " +
                "VALUES (?, ?, ?, '테스트 지역', '테스트 지역', 'NEEDS_REVIEW', 1, 1)",
            noticeId,
            regionId,
            regionPayloadId,
        )

        val baseJobId =
            insertJob(
                "META-TEST-BASE-JOB",
                currentRunId,
                "BASE_AMOUNT",
                "BASE_AMOUNT",
                "PROCESSED",
                1,
                1,
                0,
                businessType = "GOODS",
            )
        val basePayloadId =
            insertBasePayload(baseJobId, currentRunId, noticeId, "META-TEST-BASE-PAYLOAD", "BASE_AMOUNT", NOW.plusMinutes(3))
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status, updated_at) VALUES (?, 'PUBLISHED', ?)",
            noticeId,
            NOW.plusMinutes(4),
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amounts (bid_notice_id, scope, base_amount, source_input_at, source_payload_id, updated_at) VALUES (?, 'NOTICE', 100, ?, ?, ?)",
            noticeId,
            NOW.plusMinutes(3),
            basePayloadId,
            NOW.plusMinutes(4),
        )
        insertBaseAmountTarget(currentRunId, noticeId, "BASE_AMOUNT", "META-TEST-BASE-TARGET", basePayloadId)
        val purchaseJobId =
            insertJob(
                "META-TEST-PURCHASE-JOB",
                currentRunId,
                "PURCHASE_ITEM",
                "PURCHASE_ITEM",
                "PROCESSED",
                1,
                1,
                0,
                queryType = "BID_NOTICE_NO",
                businessType = "GOODS",
            )
        val purchaseTargetId =
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_purchase_item_collection_targets (collection_run_id, bid_notice_id, business_type, direct_request_key, outcome, resolved_at, apply_result) VALUES (?, ?, 'GOODS', 'META-TEST-PURCHASE-REQUEST', 'SOURCE_RECEIVED', ?, 'APPLIED') RETURNING id",
                Long::class.java,
                currentRunId,
                noticeId,
                NOW.plusMinutes(7),
            )!!
        val purchasePayloadId =
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_purchase_item_source_payloads (processing_job_id, request_key, source, source_operation, collection_mode, request_params, payload_json, fetched_at, collection_run_id, collection_operation, business_type, query_type, page_no, collection_target_id, target_page_count, item_count) VALUES (?, 'META-TEST-PURCHASE-PAYLOAD', 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb, ?, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, ?, 1, 1) RETURNING id",
                Long::class.java,
                purchaseJobId,
                NOW.plusMinutes(7),
                currentRunId,
                purchaseTargetId,
            )!!
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            purchaseTargetId,
            purchasePayloadId,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_section_states (bid_notice_id, status, applied_target_id, last_attempted_at, collection_run_id, updated_at) VALUES (?, 'HAS_ROWS', ?, ?, ?, ?)",
            noticeId,
            purchaseTargetId,
            NOW.plusMinutes(7),
            currentRunId,
            NOW.plusMinutes(8),
        )

        val resultJobId = insertJob("META-TEST-RESULT-JOB", currentRunId, "BID_RESULT", "BID_RESULT", "FAILED", 0, 0, 0)
        val resultTargetId =
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_result_collection_targets (collection_run_id, target_stage, source_operation, bid_notice_id, business_type, direct_request_key, expected_payload_count, outcome, resolved_at, recheck_phase, selected_next_check_at, updated_at) VALUES (?, 'SUMMARY', 'GET_OPENG_RESULT_LIST_INFO_THNG', ?, 'GOODS', 'META-TEST-RESULT-REQUEST', 1, 'NO_DATA', ?, 'OPENING_RESULT', ?, ?) RETURNING id",
                Long::class.java,
                currentRunId,
                noticeId,
                NOW.plusMinutes(9),
                NOW.plusMinutes(9),
                NOW.plusMinutes(10),
            )!!
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_source_payloads (processing_job_id, request_key, source, source_operation, request_scope, business_type, request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no, collection_target_id, target_page_count, item_count) VALUES (?, 'META-TEST-RESULT-PAYLOAD', 'NARA', 'GET_OPENG_RESULT_LIST_INFO_THNG', 'BID_NOTICE', 'GOODS', '{}'::jsonb, '{}'::jsonb, ?, ?, 'BID_RESULT', 1, ?, 1, 0)",
            resultJobId,
            NOW.plusMinutes(10),
            currentRunId,
            resultTargetId,
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId)
        val displayFacts = displayFactsPort.findDisplayFactsByBidNoticeId(noticeId)!!

        assertThat(facts.latestCollectionRunId).isEqualTo(currentRunId)
        assertThat(facts.lastCollectedAt).isEqualTo(OffsetDateTime.parse("2026-08-14T08:10:00+09:00"))
        assertThat(facts.lastEnrichedAt).isEqualTo(NOW.plusMinutes(10))
        assertThat(facts.currentRunOperationJobs).containsKeys(
            kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation.BID_NOTICE_LIST,
            kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation.LICENSE_LIMIT,
            kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation.PARTICIPATION_REGION,
        )
        assertThat(
            facts.currentRunOperationJobs[kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation.BID_NOTICE_LIST]
                ?.totalCount,
        ).isEqualTo(1)
        assertThat(
            facts.participationRegionStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus.HAS_ROWS)
        assertThat(facts.licenseLimitStatus).isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus.FETCH_FAILED)
        assertThat(facts.regionMappingReviewCount).isEqualTo(1)
        assertThat(
            facts.baseAmountPublicationStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus.PUBLISHED)
        assertThat(facts.aValueAcquisitionStatus).isNull()
        assertThat(facts.purchaseItemState?.hasCurrentFailure).isFalse()
        assertThat(
            facts.purchaseItemState?.lastSourceJobStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(facts.bidResultState?.hasCurrentFailure).isFalse()
        assertThat(
            facts.bidResultState?.lastSourceJobStatus,
        ).isEqualTo(kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus.FAILED)
        assertThat(facts.licenseLimitCollectionFacts.operationStatus?.name).isEqualTo("COMPLETED")
        assertThat(facts.participationRegionCollectionFacts.currentAttemptMatchesContent).isTrue()
        assertThat(facts.baseAmountCollectionFacts.requestExists).isTrue()
        assertThat(facts.baseAmountCollectionFacts.currentAttemptMatchesContent).isTrue()
        assertThat(displayFacts.bidNoticeId).isEqualTo(noticeId)
        assertThat(displayFacts.licenseLimitCollectionFacts.sourceJobStatus?.name).isEqualTo("FAILED")
        assertThat(displayFacts.participationRegionCollectionFacts.currentAttemptMatchesContent).isTrue()
        assertThat(displayFacts.baseAmountCollectionFacts.currentAttemptMatchesContent).isTrue()
    }

    @Test
    @DisplayName("지역 성공 A 뒤 실패 B는 현재 실패 상태와 A publication 성공 identity를 분리한다")
    fun findByBidNoticeIds_regionSuccessThenFailure_separatesAttemptFromPublication() {
        val noticeId = insertNotice("META-REG-SUCC-FAIL", deleted = false)
        val successRunId = insertCollectionRun("META-REGION-SUCCESS-RUN")
        val failureRunId = insertCollectionRun("META-REGION-FAILURE-RUN", status = "PARTIALLY_FAILED")
        jdbcTemplate.update(
            "UPDATE nara_collection_runs SET window_start = ?, window_end = ?, started_at = ? WHERE id = ?",
            NOW.plusHours(2),
            NOW.plusHours(3),
            NOW.plusHours(2),
            failureRunId,
        )
        val successCorePayloadId = insertCorePayload("META-REGION-SUCCESS-CORE", successRunId, "2026-08-14T09:10:00+09:00")
        val failureCorePayloadId = insertCorePayload("META-REGION-FAILURE-CORE", failureRunId, "2026-08-14T11:10:00+09:00")
        insertRunNotice(successRunId, noticeId, successCorePayloadId)
        insertRunNotice(failureRunId, noticeId, failureCorePayloadId)
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations " +
                "(collection_run_id, operation, status, error_message, updated_at) " +
                "VALUES (?, 'PARTICIPATION_REGION', 'PARTIALLY_FAILED', '현재 시도 실패', ?)",
            failureRunId,
            NOW.plusHours(3),
        )
        insertJob(
            "META-REGION-FAILURE-JOB",
            failureRunId,
            "PARTICIPATION_REGION",
            "PARTICIPATION_REGION",
            "FAILED",
            1,
            0,
            1,
        )
        insertEnrichment(noticeId, "PARTICIPATION_REGION", "FETCH_FAILED", NOW.plusHours(3), failureRunId)
        val successRegionJobId =
            insertJob(
                "META-REGION-SUCCESS-JOB",
                successRunId,
                "PARTICIPATION_REGION",
                "PARTICIPATION_REGION",
                "PROCESSED",
                1,
                1,
                0,
            )
        val successRegionPayloadId =
            insertParticipationRegionPayload(successRegionJobId, successRunId, "META-REGION-SUCCESS-PAYLOAD")
        val regionId = jdbcTemplate.queryForObject("SELECT id FROM regions LIMIT 1", Long::class.java)!!
        val publishedAt = NOW.plusMinutes(30)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_participation_region_publications " +
                "(bid_notice_id, outcome, collection_run_id, published_at) VALUES (?, 'HAS_ROWS', ?, ?)",
            noticeId,
            successRunId,
            publishedAt,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_participation_region_current_items " +
                "(bid_notice_id, region_id, source_payload_id, raw_region_name, normalized_region_name, " +
                "mapping_status, limit_sequence_no, display_order) " +
                "VALUES (?, ?, ?, '충청남도', '충청남도', 'NEEDS_REVIEW', 1, 1)",
            noticeId,
            regionId,
            successRegionPayloadId,
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId)
        val displayFacts = displayFactsPort.findDisplayFactsByBidNoticeId(noticeId)!!

        assertThat(facts.participationRegionStatus?.name).isEqualTo("FETCH_FAILED")
        assertThat(facts.regionMappingReviewCount).isEqualTo(1)
        assertThat(facts.participationRegionCollectionFacts.contentStatus?.name).isEqualTo("FETCH_FAILED")
        assertThat(facts.participationRegionCollectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(facts.participationRegionCollectionFacts.lastSuccessfulAt).isEqualTo(publishedAt)
        assertThat(displayFacts.participationRegionCollectionFacts.contentStatus?.name).isEqualTo("FETCH_FAILED")
        assertThat(displayFacts.participationRegionCollectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(displayFacts.participationRegionCollectionFacts.lastSuccessfulAt).isEqualTo(publishedAt)
    }

    @Test
    @DisplayName("업종 성공 A 뒤 실패 B는 현재 실패 상태와 A publication 성공 identity를 분리한다")
    fun findByBidNoticeIds_licenseSuccessThenFailure_separatesAttemptFromPublication() {
        val noticeId = insertNotice("META-LIC-SUCC-FAIL", deleted = false)
        val successRunId = insertCollectionRun("META-LICENSE-SUCCESS-RUN")
        val failureRunId = insertCollectionRun("META-LICENSE-FAILURE-RUN", status = "PARTIALLY_FAILED")
        jdbcTemplate.update(
            "UPDATE nara_collection_runs SET window_start = ?, window_end = ?, started_at = ? WHERE id = ?",
            NOW.plusHours(2),
            NOW.plusHours(3),
            NOW.plusHours(2),
            failureRunId,
        )
        val successCorePayloadId = insertCorePayload("META-LICENSE-SUCCESS-CORE", successRunId, "2026-08-14T09:10:00+09:00")
        val failureCorePayloadId = insertCorePayload("META-LICENSE-FAILURE-CORE", failureRunId, "2026-08-14T11:10:00+09:00")
        insertRunNotice(successRunId, noticeId, successCorePayloadId)
        insertRunNotice(failureRunId, noticeId, failureCorePayloadId)
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations " +
                "(collection_run_id, operation, status, error_code, error_message, updated_at) " +
                "VALUES (?, 'LICENSE_LIMIT', 'FAILED', 'TEST_FAILURE', '현재 시도 실패', ?)",
            failureRunId,
            NOW.plusHours(3),
        )
        insertJob(
            "META-LICENSE-FAILURE-JOB",
            failureRunId,
            "LICENSE_LIMIT",
            "LICENSE_LIMIT",
            "FAILED",
            1,
            0,
            1,
        )
        insertEnrichment(noticeId, "LICENSE_LIMIT", "FETCH_FAILED", NOW.plusHours(3), failureRunId)
        val successLicenseJobId =
            insertJob(
                "META-LICENSE-SUCCESS-JOB",
                successRunId,
                "LICENSE_LIMIT",
                "LICENSE_LIMIT",
                "PROCESSED",
                1,
                1,
                0,
            )
        val successLicensePayloadId =
            insertLicensePayload(successLicenseJobId, successRunId, "META-LICENSE-SUCCESS-PAYLOAD", noticeId)
        val publishedAt = NOW.plusMinutes(30)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_license_limit_publications " +
                "(bid_notice_id, outcome, collection_run_id, source_payload_id, published_at) " +
                "VALUES (?, 'HAS_ROWS', ?, ?, ?)",
            noticeId,
            successRunId,
            successLicensePayloadId,
            publishedAt,
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId)
        val displayFacts = displayFactsPort.findDisplayFactsByBidNoticeId(noticeId)!!

        assertThat(facts.licenseLimitStatus?.name).isEqualTo("FETCH_FAILED")
        assertThat(facts.licenseLimitCollectionFacts.contentStatus?.name).isEqualTo("FETCH_FAILED")
        assertThat(facts.licenseLimitCollectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(facts.licenseLimitCollectionFacts.lastSuccessfulAt).isEqualTo(publishedAt)
        assertThat(displayFacts.licenseLimitCollectionFacts.contentStatus?.name).isEqualTo("FETCH_FAILED")
        assertThat(displayFacts.licenseLimitCollectionFacts.currentAttemptMatchesContent).isFalse()
        assertThat(displayFacts.licenseLimitCollectionFacts.lastSuccessfulAt).isEqualTo(publishedAt)
    }

    @Test
    @DisplayName("미해결 구매품목 target은 생성시각을 마지막 시도시각으로 사용한다")
    fun findDisplayFacts_unresolvedPurchaseTarget_usesCreatedAtAsAttemptedAt() {
        val noticeId = insertNotice("META-PENDING-PURCH", deleted = false)
        val runId = insertCollectionRun("META-TEST-PENDING-PURCHASE-RUN")
        val createdAt = NOW.plusMinutes(11)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_collection_targets (collection_run_id, bid_notice_id, business_type, direct_request_key, outcome, created_at, updated_at) VALUES (?, ?, 'GOODS', 'META-TEST-PENDING-PURCHASE-REQUEST', 'PENDING', ?, ?)",
            runId,
            noticeId,
            createdAt,
            createdAt,
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId).purchaseItemCollectionFacts

        assertThat(facts.requestExists).isTrue()
        assertThat(facts.lastAttemptedAt).isEqualTo(createdAt)
        assertThat(facts.currentAttemptMatchesContent).isFalse()
    }

    @Test
    @DisplayName("구매품목 operation 진행 중 source Job이 먼저 완료되면 Admin facts는 처리 중으로 표시한다")
    fun findByBidNoticeIds_runningPurchaseOperationAndProcessedJob_projectsProcessing() {
        val noticeId = insertNotice("META-RUN-PURCHASE", deleted = false)
        val runId = insertCollectionRun("META-RUNNING-PURCHASE-RUN", status = "RUNNING")
        val corePayloadId = insertCorePayload("META-RUNNING-PURCHASE-CORE", runId, "2026-08-14T09:10:00+09:00")
        insertRunNotice(runId, noticeId, corePayloadId)
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations " +
                "(collection_run_id, operation, status, updated_at) VALUES (?, 'PURCHASE_ITEM', 'RUNNING', ?)",
            runId,
            NOW.plusMinutes(10),
        )
        val jobId =
            insertJob(
                "META-RUNNING-PURCHASE-JOB",
                runId,
                "PURCHASE_ITEM",
                "PURCHASE_ITEM",
                "PROCESSED",
                1,
                1,
                0,
                queryType = "BID_NOTICE_NO",
                businessType = "GOODS",
            )
        val targetId =
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_purchase_item_collection_targets " +
                    "(collection_run_id, bid_notice_id, business_type, direct_request_key, outcome, resolved_at) " +
                    "VALUES (?, ?, 'GOODS', 'META-RUNNING-PURCHASE-REQUEST', 'SOURCE_RECEIVED', ?) RETURNING id",
                Long::class.java,
                runId,
                noticeId,
                NOW.plusMinutes(11),
            )!!
        val payloadId =
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_purchase_item_source_payloads " +
                    "(processing_job_id, request_key, source, source_operation, collection_mode, request_params, " +
                    "payload_json, fetched_at, collection_run_id, collection_operation, business_type, query_type, " +
                    "page_no, collection_target_id, target_page_count, item_count) " +
                    "VALUES (?, 'META-RUNNING-PURCHASE-PAYLOAD', 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', " +
                    "'{}'::jsonb, '{}'::jsonb, ?, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, ?, 1, 1) RETURNING id",
                Long::class.java,
                jobId,
                NOW.plusMinutes(11),
                runId,
                targetId,
            )!!
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads (target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId).purchaseItemCollectionFacts
        val projected = BidNoticeSectionCollectionPolicy.projectEnrichment(facts)

        assertThat(facts.requestExists).isTrue()
        assertThat(facts.operationStatus?.name).isEqualTo("RUNNING")
        assertThat(facts.sourceJobStatus?.name).isEqualTo("PROCESSED")
        assertThat(facts.contentStatus).isNull()
        assertThat(facts.currentAttemptMatchesContent).isFalse()
        assertThat(projected.status.name).isEqualTo("PROCESSING")
        assertThat(projected.reasonCode.name).isEqualTo("SOURCE_PROCESSING")
    }

    @Test
    @DisplayName("최신 Run과 구매품목 target Run이 다르면 새 operation을 이전 content에 결합하지 않는다")
    fun findByBidNoticeIds_purchaseTargetFromOlderRun_preservesLegacyContent() {
        val noticeId = insertNotice("META-PURCH-MISMATCH", deleted = false)
        val targetRunId = insertCollectionRun("META-PURCHASE-TARGET-OLD-RUN")
        val latestRunId = insertCollectionRun("META-PURCHASE-LATEST-RUN", status = "RUNNING")
        val oldPayloadId = insertCorePayload("META-PURCHASE-OLD-CORE", targetRunId, "2026-08-14T09:10:00+09:00")
        val latestPayloadId = insertCorePayload("META-PURCHASE-LATEST-CORE", latestRunId, "2026-08-14T09:20:00+09:00")
        insertRunNotice(targetRunId, noticeId, oldPayloadId)
        insertRunNotice(latestRunId, noticeId, latestPayloadId)
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations " +
                "(collection_run_id, operation, status, updated_at) VALUES (?, 'PURCHASE_ITEM', 'RUNNING', ?)",
            latestRunId,
            NOW.plusMinutes(20),
        )
        val targetId =
            jdbcTemplate.queryForObject(
                "INSERT INTO bid_notice_purchase_item_collection_targets " +
                    "(collection_run_id, bid_notice_id, business_type, direct_request_key, outcome, resolved_at, apply_result) " +
                    "VALUES (?, ?, 'GOODS', 'META-PURCHASE-OLD-TARGET', 'SOURCE_RECEIVED', ?, 'APPLIED') RETURNING id",
                Long::class.java,
                targetRunId,
                noticeId,
                NOW.plusMinutes(10),
            )!!
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_section_states " +
                "(bid_notice_id, status, applied_target_id, last_attempted_at, collection_run_id, updated_at) " +
                "VALUES (?, 'HAS_ROWS', ?, ?, ?, ?)",
            noticeId,
            targetId,
            NOW.plusMinutes(10),
            targetRunId,
            NOW.plusMinutes(10),
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId).purchaseItemCollectionFacts
        val projected = BidNoticeSectionCollectionPolicy.projectEnrichment(facts)

        assertThat(facts.requestExists).isTrue()
        assertThat(facts.operationStatus).isNull()
        assertThat(facts.contentStatus?.name).isEqualTo("HAS_ROWS")
        assertThat(facts.currentAttemptMatchesContent).isTrue()
        assertThat(projected.status.name).isEqualTo("SUCCEEDED")
    }

    @Test
    @DisplayName("현재 Run에 구매품목 operation만 있고 target이 없으면 미요청 상태를 유지한다")
    fun findByBidNoticeIds_purchaseOperationWithoutTarget_projectsNotRequested() {
        val noticeId = insertNotice("META-PURCH-NO-TGT", deleted = false)
        val runId = insertCollectionRun("META-PURCHASE-NO-TARGET-RUN", status = "RUNNING")
        val corePayloadId = insertCorePayload("META-PURCHASE-NO-TARGET-CORE", runId, "2026-08-14T09:30:00+09:00")
        insertRunNotice(runId, noticeId, corePayloadId)
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations " +
                "(collection_run_id, operation, status, updated_at) VALUES (?, 'PURCHASE_ITEM', 'RUNNING', ?)",
            runId,
            NOW.plusMinutes(30),
        )

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId).purchaseItemCollectionFacts
        val projected = BidNoticeSectionCollectionPolicy.projectEnrichment(facts)

        assertThat(facts.requestExists).isFalse()
        assertThat(facts.operationStatus).isNull()
        assertThat(projected.status.name).isEqualTo("NOT_REQUESTED")
        assertThat(projected.reasonCode.name).isEqualTo("NO_COLLECTION_REQUEST")
    }

    @Test
    @DisplayName("기초금액과 A값 facts는 상태 행을 유지하고 soft-delete된 원문과 Job 상태만 제외한다")
    fun findByBidNoticeIds_softDeletedBaseAValueSources_keepsStateAndExcludesJobStatus() {
        val noticeId = insertNotice("META-DEL-SOURCE", deleted = false, bidType = "CONSTRUCTION")
        val runId = insertCollectionRun("META-TEST-DELETED-SOURCE-RUN")
        val baseJobId =
            insertJob(
                "META-TEST-DELETED-BASE-JOB",
                runId,
                "BASE_AMOUNT",
                "BASE_AMOUNT",
                "FAILED",
                0,
                0,
                0,
                businessType = "CONSTRUCTION",
            )
        val basePayloadId =
            insertBasePayload(baseJobId, runId, noticeId, "META-TEST-DELETED-BASE-PAYLOAD", "BASE_AMOUNT", NOW)
        val aJobId =
            insertJob(
                "META-TEST-DELETED-A-JOB",
                runId,
                "BASE_AMOUNT",
                "BASE_AMOUNT",
                "FAILED",
                0,
                0,
                0,
                businessType = "CONSTRUCTION",
            )
        val aPayloadId = insertBasePayload(aJobId, runId, noticeId, "META-TEST-DELETED-A-PAYLOAD", "A_VALUE", NOW)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states (bid_notice_id, publication_status) VALUES (?, 'UNCHECKED')",
            noticeId,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_a_values (bid_notice_id, acquisition_status, calculation_status, last_source_payload_id) VALUES (?, 'WAITING_BASE_AMOUNT', 'NOT_REQUESTED', ?)",
            noticeId,
            aPayloadId,
        )
        jdbcTemplate.update("UPDATE bid_notice_base_amount_source_payloads SET deleted_at = ? WHERE id = ?", NOW, basePayloadId)
        jdbcTemplate.update("UPDATE nara_source_payload_processing_jobs SET deleted_at = ? WHERE id = ?", NOW, aJobId)

        val facts = factsPort.findByBidNoticeIds(setOf(noticeId)).getValue(noticeId)

        assertThat(facts.baseAmountPublicationStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus.UNCHECKED)
        assertThat(facts.aValueAcquisitionStatus)
            .isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT)
        assertThat(facts.baseAmountSourceJobStatus).isNull()
        assertThat(facts.aValueSourceJobStatus).isNull()
    }

    @Test
    @DisplayName("GOODS/SERVICE 관리자 facts는 최신 실패에도 complete snapshot 성공시각을 유지한다")
    fun findByBidNoticeIds_classificationSnapshotAndLatestFailure_reportsStaleCompleteSnapshot() {
        val fixtures =
            listOf("GOODS", "SERVICE").mapIndexed { index, bidType ->
                insertClassificationFailureFixture(bidType, index)
            }

        val noticeIds = fixtures.mapTo(mutableSetOf()) { it.noticeId }
        val adminFacts = factsPort.findByBidNoticeIds(noticeIds)
        val displayFacts = displayFactsPort.findDisplayFactsByBidNoticeIds(noticeIds)

        fixtures.forEach { fixture ->
            val facts = adminFacts.getValue(fixture.noticeId).baseAmountCollectionFacts
            val displayInput = displayFacts.getValue(fixture.noticeId).baseAmountCollectionFacts
            val projected = BidNoticeSectionCollectionPolicy.project(facts)

            assertThat(fixture.laterClassificationPayloadAt).isAfter(fixture.snapshotAt)
            assertThat(facts.lastSuccessfulAt).isEqualTo(fixture.snapshotAt)
            assertThat(displayInput.lastSuccessfulAt).isEqualTo(fixture.snapshotAt)
            assertThat(facts.lastAttemptedAt).isEqualTo(fixture.failedAt)
            assertThat(facts.currentAttemptHasExternalFailure).isTrue()
            assertThat(facts.currentAttemptMatchesContent).isFalse()
            assertThat(projected.status.name).isEqualTo("FAILED")
            assertThat(projected.freshness.name).isEqualTo("STALE")
            assertThat(projected.lastSuccessfulAt).isEqualTo(fixture.snapshotAt)
        }
    }

    @Test
    @DisplayName("complete snapshot timestamp/payload pair 한쪽만 존재하면 C006이다")
    fun findByBidNoticeIds_incompleteSnapshotPair_throwsConsistencyError() {
        val timestampOnlyNoticeId = insertNotice("META-PAIR-AT", deleted = false)
        val payloadOnlyNoticeId = insertNotice("META-PAIR-ID", deleted = false)
        val runId = insertCollectionRun("META-INCOMPLETE-SNAPSHOT-RUN")
        val jobId =
            insertJob(
                "META-INCOMPLETE-SNAPSHOT-JOB",
                runId,
                "BASE_AMOUNT",
                "BASE_AMOUNT",
                "PROCESSED",
                1,
                1,
                0,
                businessType = "GOODS",
            )
        val payloadId =
            insertBasePayload(
                jobId,
                runId,
                payloadOnlyNoticeId,
                "META-INCOMPLETE-SNAPSHOT-PAYLOAD",
                "BASE_AMOUNT",
                NOW,
            )
        jdbcTemplate.execute(
            "ALTER TABLE bid_notice_base_amount_collection_states " +
                "DROP CONSTRAINT chk_bn_base_amount_collection_state_complete_snapshot",
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states " +
                "(bid_notice_id, publication_status, last_complete_snapshot_at) VALUES (?, 'PUBLISHED', ?)",
            timestampOnlyNoticeId,
            NOW,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states " +
                "(bid_notice_id, publication_status, last_complete_source_payload_id) VALUES (?, 'PUBLISHED', ?)",
            payloadOnlyNoticeId,
            payloadId,
        )

        listOf(timestampOnlyNoticeId, payloadOnlyNoticeId).forEach { noticeId ->
            val exception = assertThrows<MateException> { factsPort.findByBidNoticeIds(setOf(noticeId)) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
            assertThat(exception.errorCode.code).isEqualTo("C006")
        }
    }

    private fun insertClassificationFailureFixture(
        bidType: String,
        index: Int,
    ): ClassificationFailureFixture {
        val prefix = "META-$bidType-SNAPSHOT"
        val snapshotAt = NOW.plusMinutes(20L + index * 10L)
        val laterClassificationPayloadAt = snapshotAt.plusMinutes(1)
        val failedAt = snapshotAt.plusMinutes(2)
        val noticeId = insertNotice("${bidType.take(3)}-ADMIN-SNAP", deleted = false, bidType = bidType)
        val successRunId = insertCollectionRun("$prefix-SUCCESS-RUN")
        insertBaseAmountOperation(successRunId, "COMPLETED")
        val completeJobId =
            insertJob(
                "$prefix-COMPLETE-JOB",
                successRunId,
                "BASE_AMOUNT",
                "BASE_AMOUNT",
                "PROCESSED",
                1,
                1,
                0,
                businessType = bidType,
            )
        val completePayloadId =
            insertBasePayload(
                completeJobId,
                successRunId,
                noticeId,
                "$prefix-COMPLETE-PAYLOAD",
                "BASE_AMOUNT",
                snapshotAt,
            )
        val laterRunId = insertCollectionRun("$prefix-LATER-RUN")
        insertBaseAmountOperation(laterRunId, "COMPLETED")
        val laterJobId =
            insertJob(
                "$prefix-LATER-JOB",
                laterRunId,
                "BASE_AMOUNT",
                "BASE_AMOUNT",
                "PROCESSED",
                1,
                1,
                0,
                businessType = bidType,
            )
        val laterPayloadId =
            insertBasePayload(
                laterJobId,
                laterRunId,
                noticeId,
                "$prefix-LATER-PAYLOAD",
                "BASE_AMOUNT",
                laterClassificationPayloadAt,
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_states " +
                "(bid_notice_id, publication_status, last_complete_snapshot_at, last_complete_source_payload_id, updated_at) " +
                "VALUES (?, 'PUBLISHED', ?, ?, ?)",
            noticeId,
            snapshotAt,
            completePayloadId,
            snapshotAt,
        )
        insertClassificationBaseAmount(noticeId, "1", 100, completePayloadId, snapshotAt)
        insertClassificationBaseAmount(noticeId, "2", 200, laterPayloadId, laterClassificationPayloadAt)

        val failedRunId = insertCollectionRun("$prefix-FAILED-RUN", status = "FAILED")
        insertBaseAmountOperation(failedRunId, "FAILED")
        val failedRequestKey = "$prefix-FAILED-REQUEST"
        val failureEventId = insertBaseAmountExternalFailure(failedRunId, noticeId, failedRequestKey, failedAt)
        jdbcTemplate.update(
            "INSERT INTO bid_notice_base_amount_collection_run_targets " +
                "(collection_run_id, bid_notice_id, business_type, target_type, selected_next_check_at, request_key, " +
                "external_failure_event_id, updated_at) VALUES (?, ?, ?, 'BASE_AMOUNT', ?, ?, ?, ?)",
            failedRunId,
            noticeId,
            bidType,
            failedAt,
            failedRequestKey,
            failureEventId,
            failedAt,
        )
        return ClassificationFailureFixture(
            noticeId = noticeId,
            snapshotAt = snapshotAt,
            laterClassificationPayloadAt = laterClassificationPayloadAt,
            failedAt = failedAt,
        )
    }

    private fun insertBaseAmountOperation(
        runId: Long,
        status: String,
    ) = jdbcTemplate.update(
        "INSERT INTO nara_collection_run_operations " +
            "(collection_run_id, operation, status, error_code, error_message, updated_at) " +
            "VALUES (?, 'BASE_AMOUNT', ?, CASE WHEN ? = 'FAILED' THEN 'TEST_FAILURE' ELSE NULL END, " +
            "CASE WHEN ? = 'FAILED' THEN 'test failure' ELSE NULL END, ?)",
        runId,
        status,
        status,
        status,
        NOW,
    )

    private fun insertClassificationBaseAmount(
        noticeId: Long,
        bidClassificationNo: String,
        baseAmount: Long,
        payloadId: Long,
        sourceInputAt: OffsetDateTime,
        deletedAt: OffsetDateTime? = null,
    ) = jdbcTemplate.update(
        "INSERT INTO bid_notice_base_amounts " +
            "(bid_notice_id, scope, bid_classification_no, base_amount, source_input_at, source_payload_id, " +
            "updated_at, deleted_at) VALUES (?, 'CLASSIFICATION', ?, ?, ?, ?, ?, ?)",
        noticeId,
        bidClassificationNo,
        baseAmount,
        sourceInputAt,
        payloadId,
        sourceInputAt,
        deletedAt,
    )

    private fun insertBaseAmountExternalFailure(
        runId: Long,
        noticeId: Long,
        requestKey: String,
        failedAt: OffsetDateTime,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notice_base_amount_collection_failure_events " +
                "(request_key, collection_run_id, bid_notice_id, target_type, failure_source, " +
                "error_code, error_message, failed_at) " +
                "VALUES (?, ?, ?, 'BASE_AMOUNT', 'NARA_CALL', 'TEST_FAILURE', 'test failure', ?) RETURNING id",
            Long::class.java,
            requestKey,
            runId,
            noticeId,
            failedAt,
        )!!

    private fun insertNotice(
        noticeNo: String,
        deleted: Boolean,
        bidType: String = "GOODS",
    ): Long =
        jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, updated_at, deleted_at)
            VALUES (?, '000', ?, ?, 'NORMAL', ?, CASE WHEN ? THEN ? ELSE NULL END) RETURNING id
            """.trimIndent(),
            Long::class.java,
            noticeNo,
            noticeNo,
            bidType,
            NOW,
            deleted,
            NOW,
        ) ?: error("notice id missing")

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T09:00:00+09:00")
    }

    private data class ClassificationFailureFixture(
        val noticeId: Long,
        val snapshotAt: OffsetDateTime,
        val laterClassificationPayloadAt: OffsetDateTime,
        val failedAt: OffsetDateTime,
    )

    private fun insertCollectionRun(
        runKey: String,
        status: String = "COMPLETED",
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO nara_collection_runs " +
                "(collection_run_key, collection_mode, window_start, window_end, status, started_at) " +
                "VALUES (?, 'INCREMENTAL', ?, ?, ?, ?) RETURNING id",
            Long::class.java,
            runKey,
            NOW,
            NOW.plusHours(1),
            status,
            NOW,
        )!!

    private fun insertCorePayload(
        requestKey: String,
        runId: Long,
        fetchedAt: String,
    ): Long {
        val jobId =
            insertJob(
                "$requestKey-JOB",
                runId,
                "BID_NOTICE_LIST",
                "BID_NOTICE_LIST",
                "PROCESSED",
                1,
                1,
                0,
                queryType = "REGISTERED_AT",
                businessType = "GOODS",
            )
        return jdbcTemplate.queryForObject(
            "INSERT INTO bid_notice_source_payloads (processing_job_id, source, operation, collection_mode, request_key, request_params, payload_json, fetched_at, item_count, collection_run_id, collection_operation) VALUES (?, 'NARA', 'GET_BID_PBLANC_LIST_INFO', 'INCREMENTAL', ?, '{}'::jsonb, '{}'::jsonb, ?, 1, ?, 'BID_NOTICE_LIST') RETURNING id",
            Long::class.java,
            jobId,
            requestKey,
            OffsetDateTime.parse(fetchedAt),
            runId,
        )!!
    }

    private fun insertRunNotice(
        runId: Long,
        noticeId: Long,
        payloadId: Long,
    ) = jdbcTemplate.update(
        "INSERT INTO nara_collection_run_notices (collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord, source_payload_id) SELECT ?, id, bid_ntce_no, bid_ntce_ord, ? FROM bid_notices WHERE id = ?",
        runId,
        payloadId,
        noticeId,
    )

    private fun insertJob(
        requestKey: String,
        runId: Long,
        payloadType: String,
        operation: String,
        status: String,
        itemCount: Int,
        succeeded: Int,
        failed: Int,
        queryType: String? = null,
        businessType: String? = null,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status, query_type, business_type, item_count, succeeded_item_count, failed_item_count, excluded_item_count, processing_attempt_count, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 1, ?) RETURNING id",
            Long::class.java,
            payloadType,
            requestKey,
            runId,
            operation,
            if (queryType ==
                null
            ) {
                null
            } else {
                1
            },
            status,
            queryType,
            businessType,
            itemCount,
            succeeded,
            failed,
            NOW,
        )!!

    private fun insertEnrichment(
        noticeId: Long,
        type: String,
        status: String,
        updatedAt: OffsetDateTime,
        collectionRunId: Long? = null,
    ) = jdbcTemplate.update(
        "INSERT INTO bid_notice_enrichment_statuses (bid_notice_id, enrichment_type, status, processed_at, updated_at, collection_run_id) VALUES (?, ?, ?, ?, ?, ?)",
        noticeId,
        type,
        status,
        updatedAt,
        updatedAt,
        collectionRunId,
    )

    private fun insertParticipationRegionPayload(
        jobId: Long,
        runId: Long,
        requestKey: String,
    ): Long {
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET page_no = 1 WHERE id = ?",
            jobId,
        )
        return jdbcTemplate.queryForObject(
            """
            INSERT INTO bid_notice_participation_region_source_payloads (
                processing_job_id,
                source,
                operation,
                request_key,
                request_params,
                payload_json,
                fetched_at,
                item_count,
                collection_run_id,
                collection_operation,
                request_scope
            ) VALUES (?, 'NARA', 'test', ?, '{"pageNo":1}'::jsonb, '{}'::jsonb, ?, 1, ?, 'PARTICIPATION_REGION', 'WINDOW')
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            jobId,
            requestKey,
            NOW,
            runId,
        )!!
    }

    private fun insertLicensePayload(
        jobId: Long,
        runId: Long,
        requestKey: String,
        noticeId: Long,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notice_license_limit_source_payloads " +
                "(processing_job_id, source, operation, request_key, request_params, payload_json, fetched_at, " +
                "item_count, raw_bid_ntce_no, raw_bid_ntce_ord, request_scope, collection_run_id, collection_operation) " +
                "SELECT ?, 'NARA', 'test', ?, '{}'::jsonb, '{}'::jsonb, ?, 1, bid_ntce_no, bid_ntce_ord, " +
                "'BID_NOTICE', ?, 'LICENSE_LIMIT' FROM bid_notices WHERE id = ? RETURNING id",
            Long::class.java,
            jobId,
            requestKey,
            NOW,
            runId,
            noticeId,
        )!!

    private fun insertBaseAmountTarget(
        runId: Long,
        noticeId: Long,
        targetType: String,
        requestKey: String,
        payloadId: Long,
    ) = jdbcTemplate.update(
        "INSERT INTO bid_notice_base_amount_collection_run_targets (collection_run_id, bid_notice_id, target_type, business_type, selected_next_check_at, request_key, source_payload_id, updated_at) SELECT ?, id, ?, bid_type, ?, ?, ?, ? FROM bid_notices WHERE id = ?",
        runId,
        targetType,
        NOW,
        requestKey,
        payloadId,
        NOW,
        noticeId,
    )

    private fun insertBasePayload(
        jobId: Long,
        runId: Long,
        noticeId: Long,
        requestKey: String,
        operation: String,
        fetchedAt: OffsetDateTime,
    ): Long =
        jdbcTemplate.queryForObject(
            "INSERT INTO bid_notice_base_amount_source_payloads (processing_job_id, collection_run_id, collection_operation, source_operation, business_type, request_scope, request_key, request_params, target_bid_notice_id, requested_bid_ntce_no, requested_bid_ntce_ord, payload_json, fetched_at) SELECT ?, ?, 'BASE_AMOUNT', ?, bid_type, 'BID_NOTICE', ?, '{}'::jsonb, id, bid_ntce_no, bid_ntce_ord, '{}'::jsonb, ? FROM bid_notices WHERE id = ? RETURNING id",
            Long::class.java,
            jobId,
            runId,
            operation,
            requestKey,
            fetchedAt,
            noticeId,
        )!!
}
