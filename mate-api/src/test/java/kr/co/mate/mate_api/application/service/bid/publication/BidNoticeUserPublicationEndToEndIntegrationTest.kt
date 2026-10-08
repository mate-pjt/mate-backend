package kr.co.mate.mate_api.application.service.bid.publication

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQuery
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertPageQuery
import kr.co.mate.mate_api.application.port.input.bidnoticealert.AccountBidNoticeAlertUseCase
import kr.co.mate.mate_api.application.port.input.bidnoticealert.ChangeAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.SaveAccountBidNoticeAlertCommand
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bidnoticealert.AccountBidNoticeAlertCategory
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 실제 공고 저장부터 하위 수집 종료, 사용자 공개 처리와 공고 조회·알림까지 MAT-185 전체 흐름을 PostgreSQL에서 검증한다.
 *
 * 테스트가 공개 기록을 직접 만들지 않고 수집 결과를 실제 처리 순서로 전달해, 운영 코드가 필수 수집 확인과 공개 기록을 만들게 한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
// TRUNCATE CASCADE가 업종 seed까지 지우므로 다음 클래스가 이 DB를 재사용하지 않게 한다.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BidNoticeUserPublicationEndToEndIntegrationTest {
    @Autowired private lateinit var notices: BidNoticePersistencePort

    @Autowired private lateinit var coordinator: NaraCollectionRunOperationPublicationCoordinator

    @Autowired private lateinit var adminQueries: AdminBidNoticeListQueryUseCase

    @Autowired private lateinit var userQueries: BidNoticeQueryUseCase

    @Autowired private lateinit var attachmentQueries: BidNoticeAttachmentQueryUseCase

    @Autowired private lateinit var alerts: AccountBidNoticeAlertUseCase

    @Autowired private lateinit var alertLifecycle: AccountBidNoticeAlertLifecyclePort

    @Autowired private lateinit var transactions: TransactionTemplate

    @Autowired private lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE nara_collection_runs, bid_notices, accounts RESTART IDENTITY CASCADE")
    }

    @Test
    fun `construction stays private until all raw attempts then remains public across retry and replay`() {
        val notice = saveNotice("MAT185-CONSTRUCTION", BidType.CONSTRUCTION)
        val accountId = insertAccount("mat185-construction@example.com")

        // 저장 직후에는 관리자만 공고를 볼 수 있고 모든 사용자 진입점은 같은 미존재 경계에 머문다.
        assertThat(requirements(notice.id)).containsExactly("BASE_AMOUNT", "LICENSE_LIMIT", "PARTICIPATION_REGION")
        assertAdminVisible(notice)
        assertUserBoundariesBlocked(notice, accountId)
        assertThat(alertRowCount(accountId, notice.id)).isZero()

        // 기존 알림 이력은 lifecycle 경계로만 준비하고, 사용자 관리 목록이 미공개 공고를 숨기는지 확인한다.
        val historicalRegisteredAt = at(2)
        transactions.executeWithoutResult {
            alertLifecycle.activate(SaveAccountBidNoticeAlertCommand(accountId, notice.id, historicalRegisteredAt))
        }
        assertThat(managedAlertIds(accountId)).doesNotContain(notice.id)

        val licenseRun = insertRun("CONSTRUCTION-LICENSE", NaraCollectionRunOperation.LICENSE_LIMIT, terminal = true, at(5))
        insertRunNotice(licenseRun, notice.id)
        insertEnrichment(notice.id, licenseRun, "LICENSE_LIMIT", "HAS_ROWS", at(5))
        completeAndProject(licenseRun, NaraCollectionRunOperation.LICENSE_LIMIT, at(5))

        val regionRun = insertRun("CONSTRUCTION-REGION", NaraCollectionRunOperation.PARTICIPATION_REGION)
        insertRunNotice(regionRun, notice.id)
        insertEnrichment(notice.id, regionRun, "PARTICIPATION_REGION", "FETCH_FAILED", at(6))
        failAndProject(regionRun, NaraCollectionRunOperation.PARTICIPATION_REGION, at(6))

        // 두 요구사항에 실제 terminal 근거가 있어도 마지막 기초금액 시도 전에는 모든 사용자 우회가 계속 차단된다.
        assertThat(publishedAt(notice.id)).isNull()
        assertAdminVisible(notice)
        assertUserBoundariesBlocked(notice, accountId)
        assertThat(managedAlertIds(accountId)).doesNotContain(notice.id)

        val baseRun = insertRun("CONSTRUCTION-BASE", NaraCollectionRunOperation.BASE_AMOUNT)
        insertRunNotice(baseRun, notice.id)
        insertManualBaseNoData(baseRun, notice, "CONSTRUCTION-BASE", at(7))
        completeAndProject(baseRun, NaraCollectionRunOperation.BASE_AMOUNT, at(7))

        assertThat(publicationCount(notice.id)).isEqualTo(1)
        assertThat(publishedAt(notice.id)).isEqualTo(at(7))
        assertThat(requirementOutcome(notice.id, "LICENSE_LIMIT")).isEqualTo("HAS_ROWS")
        assertThat(requirementOutcome(notice.id, "PARTICIPATION_REGION")).isEqualTo("FAILED")
        assertThat(requirementOutcome(notice.id, "BASE_AMOUNT")).isEqualTo("NO_ROWS")
        assertPublishedUserAccess(notice, expectedClassificationCount = 0)

        val activation = alerts.activate(ChangeAccountBidNoticeAlertCommand(accountId, notice.id))
        assertThat(activation.active).isTrue()
        assertThat(activation.registeredAt).isEqualTo(historicalRegisteredAt)
        assertThat(managedAlertIds(accountId)).containsExactly(notice.id)

        val requirementsBeforeRetry = requirementSnapshots(notice.id)
        val publishedAtBeforeRetry = publishedAt(notice.id)
        val retryRun = insertRun("CONSTRUCTION-RETRY", NaraCollectionRunOperation.LICENSE_LIMIT)
        insertRunNotice(retryRun, notice.id)
        moveEnrichmentToRetry(notice.id, retryRun, "LICENSE_LIMIT", "UNKNOWN", at(9))
        failAndProject(retryRun, NaraCollectionRunOperation.LICENSE_LIMIT, at(9))
        failAndProject(retryRun, NaraCollectionRunOperation.LICENSE_LIMIT, at(9))

        assertThat(requirementSnapshots(notice.id)).isEqualTo(requirementsBeforeRetry)
        assertThat(publishedAt(notice.id)).isEqualTo(publishedAtBeforeRetry)
        assertThat(publicationCount(notice.id)).isEqualTo(1)
        assertPublishedUserAccess(notice, expectedClassificationCount = 0)
        assertThat(managedAlertIds(accountId)).containsExactly(notice.id)
    }

    @Test
    fun `goods and service require trusted purchase attempts and zero classifications remain usable`() {
        val goods = saveNotice("MAT185-GOODS", BidType.GOODS)
        val service = saveNotice("MAT185-SERVICE", BidType.SERVICE)
        val expectedRequirements = listOf("BASE_AMOUNT", "LICENSE_LIMIT", "PARTICIPATION_REGION", "PURCHASE_ITEM")

        assertThat(requirements(goods.id)).isEqualTo(expectedRequirements)
        assertThat(requirements(service.id)).isEqualTo(expectedRequirements)
        assertAdminVisible(goods)
        assertAdminVisible(service)

        val licenseRun = insertRun("NON-CONSTRUCTION-LICENSE", NaraCollectionRunOperation.LICENSE_LIMIT, terminal = true, at(8))
        listOf(goods, service).forEach { notice ->
            insertRunNotice(licenseRun, notice.id)
            insertEnrichment(notice.id, licenseRun, "LICENSE_LIMIT", "NO_ROWS", at(8))
        }
        completeAndProject(licenseRun, NaraCollectionRunOperation.LICENSE_LIMIT, at(8))

        val regionRun = insertRun("NON-CONSTRUCTION-REGION", NaraCollectionRunOperation.PARTICIPATION_REGION, terminal = true, at(9))
        listOf(goods, service).forEach { notice ->
            insertRunNotice(regionRun, notice.id)
            insertEnrichment(notice.id, regionRun, "PARTICIPATION_REGION", "UNKNOWN", at(9))
        }
        completeAndProject(regionRun, NaraCollectionRunOperation.PARTICIPATION_REGION, at(9))

        listOf(goods, service).forEach { notice ->
            val baseRun = insertRun("${notice.number}-BASE", NaraCollectionRunOperation.BASE_AMOUNT)
            insertRunNotice(baseRun, notice.id)
            insertManualBaseNoData(baseRun, notice, "${notice.number}-BASE", at(10))
            completeAndProject(baseRun, NaraCollectionRunOperation.BASE_AMOUNT, at(10))
        }

        // 공통 세 요구사항이 모두 끝나도 구매품목 시도가 없으면 물품·용역 공고는 공개되지 않는다.
        listOf(goods, service).forEach { notice ->
            assertThat(publishedAt(notice.id)).isNull()
            assertPublicListsVisible(notice, expected = false)
            assertResourceNotFound { userQueries.getBidNotice(BidNoticeDetailQuery(notice.id)) }
        }

        val goodsPurchaseRun = insertRun("GOODS-PURCHASE", NaraCollectionRunOperation.PURCHASE_ITEM, terminal = true, at(11))
        insertRunNotice(goodsPurchaseRun, goods.id)
        insertPurchaseNoRows(goodsPurchaseRun, goods, "GOODS-PURCHASE", at(11))
        completeAndProject(goodsPurchaseRun, NaraCollectionRunOperation.PURCHASE_ITEM, at(11))

        assertThat(requirementOutcome(goods.id, "PURCHASE_ITEM")).isEqualTo("NO_ROWS")
        assertThat(publishedAt(goods.id)).isEqualTo(at(11))
        assertThat(publishedAt(service.id)).isNull()
        assertZeroClassificationUserAccess(goods)
        assertPublicListsVisible(service, expected = false)

        val servicePurchaseRun = insertRun("SERVICE-PURCHASE", NaraCollectionRunOperation.PURCHASE_ITEM)
        insertRunNotice(servicePurchaseRun, service.id)
        insertPurchaseExternalFailure(servicePurchaseRun, service, "SERVICE-PURCHASE", at(12))
        failAndProject(servicePurchaseRun, NaraCollectionRunOperation.PURCHASE_ITEM, at(12))

        assertThat(requirementOutcome(service.id, "PURCHASE_ITEM")).isEqualTo("FAILED")
        assertThat(publishedAt(service.id)).isEqualTo(at(12))
        assertThat(publicationCount(goods.id)).isEqualTo(1)
        assertThat(publicationCount(service.id)).isEqualTo(1)
        assertZeroClassificationUserAccess(service)
        assertAdminVisible(goods)
        assertAdminVisible(service)
    }

    private fun saveNotice(
        number: String,
        bidType: BidType,
    ): NoticeFixture {
        notices.upsertAll(
            listOf(
                BidNoticeUpsertCommand(
                    bidNtceNo = number,
                    bidNtceOrd = "00",
                    sourceVersionAt = at(1),
                    noticeName = "$number 공개 전환 검증",
                    noticePublishedAt = at(1),
                    bidType = bidType,
                    bidBeginDate = LocalDateTime.of(2099, 1, 1, 9, 0),
                    bidEndDate = LocalDateTime.of(2099, 1, 2, 18, 0),
                    openDate = LocalDateTime.of(2099, 1, 3, 10, 0),
                ),
            ),
        )
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM bid_notices WHERE bid_ntce_no=? AND bid_ntce_ord='00'",
                    Long::class.java,
                    number,
                ),
            )
        return NoticeFixture(id, number, bidType)
    }

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun assertAdminVisible(notice: NoticeFixture) {
        val result =
            adminQueries.getBidNotices(
                AdminBidNoticeListQuery(publicQuery = BidNoticeListQuery(keyword = notice.number)),
            )
        val item = result.items.single { it.notice.id == notice.id }
        assertThat(item.admin.userPublished).isEqualTo(publishedAt(notice.id) != null)
    }

    private fun assertUserBoundariesBlocked(
        notice: NoticeFixture,
        accountId: Long,
    ) {
        assertPublicListsVisible(notice, expected = false)
        assertResourceNotFound { userQueries.getBidNotice(BidNoticeDetailQuery(notice.id)) }
        assertResourceNotFound { attachmentQueries.get(BidNoticeAttachmentQuery(notice.id)) }
        assertResourceNotFound { alerts.activate(ChangeAccountBidNoticeAlertCommand(accountId, notice.id)) }
    }

    private fun assertPublishedUserAccess(
        notice: NoticeFixture,
        expectedClassificationCount: Int,
    ) {
        assertPublicListsVisible(notice, expected = true)
        val detail = userQueries.getBidNotice(BidNoticeDetailQuery(notice.id))
        assertThat(detail.id).isEqualTo(notice.id)
        assertThat(detail.classificationContext.knownClassificationCount).isEqualTo(expectedClassificationCount)
        assertThat(attachmentQueries.get(BidNoticeAttachmentQuery(notice.id)).attachments).isEmpty()
    }

    private fun assertZeroClassificationUserAccess(notice: NoticeFixture) {
        assertThat(purchaseClassificationCount(notice.id)).isZero()
        assertPublishedUserAccess(notice, expectedClassificationCount = 0)

        val detail = userQueries.getBidNotice(BidNoticeDetailQuery(notice.id))
        assertThat(detail.classificationContext.selectedBidClsfcNo).isNull()
        assertThat(detail.classificationContext.classifications).isEmpty()

        val item =
            userQueries
                .getBidNotices(BidNoticeListQuery(view = BidNoticeListView.ALL, keyword = notice.number))
                .items
                .single()
        assertThat(requireNotNull(item.row).kind).isEqualTo(BidNoticeListRowKind.NOTICE)
        assertThat(item.row?.bidClsfcNo).isNull()
        assertThat(item.row?.knownClassificationCount).isZero()
    }

    private fun assertPublicListsVisible(
        notice: NoticeFixture,
        expected: Boolean,
    ) {
        val legacyIds =
            userQueries
                .getBidNotices(BidNoticeListQuery(keyword = notice.number))
                .items
                .map { it.id }
        val rowIds =
            userQueries
                .getBidNotices(BidNoticeListQuery(view = BidNoticeListView.ALL, keyword = notice.number))
                .items
                .map { it.id }
        if (expected) {
            assertThat(legacyIds).containsExactly(notice.id)
            assertThat(rowIds).containsExactly(notice.id)
        } else {
            assertThat(legacyIds).doesNotContain(notice.id)
            assertThat(rowIds).doesNotContain(notice.id)
        }
    }

    private fun assertResourceNotFound(block: () -> Unit) {
        assertThatThrownBy { block() }
            .isInstanceOfSatisfying(MateException::class.java) { error ->
                assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
    }

    private fun managedAlertIds(accountId: Long): List<Long> =
        alerts
            .getPage(AccountBidNoticeAlertPageQuery(accountId, AccountBidNoticeAlertCategory.GENERAL, 0, 20))
            .content
            .map { it.bidNoticeId }

    private fun insertRun(
        key: String,
        operation: NaraCollectionRunOperation,
        terminal: Boolean = false,
        completedAt: OffsetDateTime? = null,
    ): Long {
        val runId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO nara_collection_runs(
                        collection_run_key, collection_mode, window_start, window_end, status, started_at
                    ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "$key-${UUID.randomUUID()}",
                    at(1),
                    at(20),
                    at(1),
                ),
            )
        jdbc.update(
            """
            INSERT INTO nara_collection_run_operations(
                collection_run_id, operation, status, total_count, fetched_count, source_payload_count,
                started_at, completed_at
            ) VALUES (?, 'BID_NOTICE_LIST', 'COMPLETED', 1, 1, 1, ?, ?)
            """.trimIndent(),
            runId,
            at(1),
            at(2),
        )
        if (terminal) {
            jdbc.update(
                """
                INSERT INTO nara_collection_run_operations(
                    collection_run_id, operation, status, total_count, fetched_count, source_payload_count,
                    started_at, completed_at
                ) VALUES (?, ?, 'COMPLETED', 0, 0, 0, ?, ?)
                """.trimIndent(),
                runId,
                operation.name,
                at(2),
                requireNotNull(completedAt),
            )
        } else {
            jdbc.update(
                """
                INSERT INTO nara_collection_run_operations(collection_run_id, operation, status, started_at)
                VALUES (?, ?, 'RUNNING', ?)
                """.trimIndent(),
                runId,
                operation.name,
                at(2),
            )
        }
        return runId
    }

    private fun insertRunNotice(
        runId: Long,
        noticeId: Long,
    ) {
        jdbc.update(
            """
            INSERT INTO nara_collection_run_notices(collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord)
            SELECT ?, id, bid_ntce_no, bid_ntce_ord FROM bid_notices WHERE id=?
            """.trimIndent(),
            runId,
            noticeId,
        )
    }

    private fun insertEnrichment(
        noticeId: Long,
        runId: Long,
        type: String,
        status: String,
        attemptedAt: OffsetDateTime,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_enrichment_statuses(
                bid_notice_id, enrichment_type, status, collection_run_id, processed_at
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            type,
            status,
            runId,
            attemptedAt,
        )
    }

    private fun moveEnrichmentToRetry(
        noticeId: Long,
        runId: Long,
        type: String,
        status: String,
        attemptedAt: OffsetDateTime,
    ) {
        assertThat(
            jdbc.update(
                """
                UPDATE bid_notice_enrichment_statuses
                SET status=?, collection_run_id=?, processed_at=?, updated_at=?
                WHERE bid_notice_id=? AND enrichment_type=? AND deleted_at IS NULL
                """.trimIndent(),
                status,
                runId,
                attemptedAt,
                attemptedAt,
                noticeId,
                type,
            ),
        ).isEqualTo(1)
    }

    private fun insertManualBaseNoData(
        runId: Long,
        notice: NoticeFixture,
        key: String,
        completedAt: OffsetDateTime,
    ) {
        val jobId = insertProcessedJob(runId, "BASE_AMOUNT", notice.bidType.name, key, completedAt)
        val requestId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notice_base_amount_manual_collection_requests(
                        manual_execution_id, idempotency_key, bid_notice_id, target_type, business_type,
                        status, collection_run_id, request_key, processing_job_id, processing_token,
                        processing_started_at, requested_by_principal, completed_at
                    ) VALUES (?, ?, ?, 'BASE_AMOUNT', ?, 'NO_DATA', ?, ?, ?, ?, ?, 'mat185-e2e', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    UUID.randomUUID(),
                    "$key-IDEMPOTENCY",
                    notice.id,
                    notice.bidType.name,
                    runId,
                    "$key-REQUEST",
                    jobId,
                    UUID.randomUUID(),
                    at(2),
                    completedAt,
                ),
            )
        jdbc.update(
            """
            INSERT INTO bid_notice_base_amount_source_payloads(
                processing_job_id, collection_run_id, collection_operation, source_operation,
                business_type, request_scope, request_key, request_params, target_bid_notice_id,
                requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at,
                manual_collection_request_id
            ) VALUES (?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', ?, 'BID_NOTICE', ?, '{}'::jsonb, ?, ?, '00', 0,
                      '{}'::jsonb, ?, ?)
            """.trimIndent(),
            jobId,
            runId,
            notice.bidType.name,
            "$key-PAYLOAD",
            notice.id,
            notice.number,
            completedAt.minusMinutes(1),
            requestId,
        )
    }

    private fun insertPurchaseNoRows(
        runId: Long,
        notice: NoticeFixture,
        key: String,
        attemptedAt: OffsetDateTime,
    ) {
        val targetId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_targets(
                        collection_run_id, bid_notice_id, business_type, direct_request_key,
                        expected_direct_payload_count
                    ) VALUES (?, ?, ?, ?, 1)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    notice.id,
                    notice.bidType.name,
                    "$key-TARGET",
                ),
            )
        val jobId = insertProcessedJob(runId, "PURCHASE_ITEM", notice.bidType.name, key, attemptedAt, "BID_NOTICE_NO", 1)
        val payloadId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_source_payloads(
                        processing_job_id, request_key, source, source_operation, collection_mode,
                        request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                        business_type, query_type, page_no, collection_target_id, target_page_count, item_count
                    ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb,
                              ?, ?, 'PURCHASE_ITEM', ?, 'BID_NOTICE_NO', 1, ?, 1, 0)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    "$key-PAYLOAD",
                    attemptedAt.minusMinutes(1),
                    runId,
                    notice.bidType.name,
                    targetId,
                ),
            )
        jdbc.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads(target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
        jdbc.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome='SOURCE_RECEIVED', resolved_at=?, apply_result='APPLIED', updated_at=?
            WHERE id=?
            """.trimIndent(),
            attemptedAt.minusMinutes(1),
            attemptedAt,
            targetId,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_section_states(
                bid_notice_id, status, applied_target_id, last_successful_collected_at,
                last_attempted_at, collection_run_id
            ) VALUES (?, 'NO_ROWS', ?, ?, ?, ?)
            """.trimIndent(),
            notice.id,
            targetId,
            attemptedAt,
            attemptedAt,
            runId,
        )
    }

    private fun insertPurchaseExternalFailure(
        runId: Long,
        notice: NoticeFixture,
        key: String,
        failedAt: OffsetDateTime,
    ) {
        val directRequestKey = "$key-TARGET"
        val targetId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_targets(
                        collection_run_id, bid_notice_id, business_type, direct_request_key
                    ) VALUES (?, ?, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    runId,
                    notice.id,
                    notice.bidType.name,
                    directRequestKey,
                ),
            )
        val failureId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_failure_events(
                        target_id, direct_request_key, error_code, error_message, failed_at
                    ) VALUES (?, ?, 'NARA_FAILURE', 'trusted external failure', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetId,
                    directRequestKey,
                    failedAt,
                ),
            )
        jdbc.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome='EXTERNAL_FAILED', external_failure_event_id=?, resolved_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            failureId,
            failedAt,
            failedAt,
            targetId,
        )
    }

    private fun insertProcessedJob(
        runId: Long,
        operation: String,
        businessType: String,
        key: String,
        processedAt: OffsetDateTime,
        queryType: String? = null,
        pageNo: Int? = null,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(
                    payload_type, request_key, collection_run_id, collection_operation, business_type,
                    query_type, page_no, status, processing_attempt_count, item_count, succeeded_item_count,
                    failed_item_count, excluded_item_count, processed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PROCESSED', 1, 0, 0, 0, 0, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                operation,
                "$key-JOB",
                runId,
                operation,
                businessType,
                queryType,
                pageNo,
                processedAt,
            ),
        )

    private fun completeAndProject(
        runId: Long,
        operation: NaraCollectionRunOperation,
        completedAt: OffsetDateTime,
    ) {
        transactions.executeWithoutResult {
            coordinator.completeAndProject(NaraCollectionRunOperationCompleteSaveCommand(runId, operation, completedAt))
        }
    }

    private fun failAndProject(
        runId: Long,
        operation: NaraCollectionRunOperation,
        failedAt: OffsetDateTime,
    ) {
        transactions.executeWithoutResult {
            coordinator.failAndProject(
                NaraCollectionRunOperationFailureSaveCommand(
                    collectionRunId = runId,
                    operation = operation,
                    errorCode = "MAT185_E2E_FAILURE",
                    errorMessage = "trusted terminal evidence failure",
                    failedAt = failedAt,
                ),
            )
        }
    }

    private fun requirements(noticeId: Long): List<String> =
        jdbc.queryForList(
            """
            SELECT requirement_type
            FROM bid_notice_user_publication_requirements
            WHERE bid_notice_id=?
            ORDER BY requirement_type
            """.trimIndent(),
            String::class.java,
            noticeId,
        )

    private fun requirementSnapshots(noticeId: Long): List<RequirementSnapshot> =
        jdbc.query(
            """
            SELECT requirement_type, first_attempted_at, first_outcome, evidence_kind, evidence_collection_run_id
            FROM bid_notice_user_publication_requirements
            WHERE bid_notice_id=?
            ORDER BY requirement_type
            """.trimIndent(),
            { row, _ ->
                RequirementSnapshot(
                    type = row.getString("requirement_type"),
                    firstAttemptedAt = row.getObject("first_attempted_at", OffsetDateTime::class.java),
                    outcome = row.getString("first_outcome"),
                    evidenceKind = row.getString("evidence_kind"),
                    evidenceRunId = row.getLong("evidence_collection_run_id"),
                )
            },
            noticeId,
        )

    private fun requirementOutcome(
        noticeId: Long,
        type: String,
    ): String? =
        jdbc.queryForObject(
            """
            SELECT first_outcome
            FROM bid_notice_user_publication_requirements
            WHERE bid_notice_id=? AND requirement_type=?
            """.trimIndent(),
            String::class.java,
            noticeId,
            type,
        )

    private fun publishedAt(noticeId: Long): OffsetDateTime? =
        jdbc
            .query(
                "SELECT published_at FROM bid_notice_user_publications WHERE bid_notice_id=?",
                { row, _ -> row.getObject("published_at", OffsetDateTime::class.java) },
                noticeId,
            ).singleOrNull()

    private fun publicationCount(noticeId: Long): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_user_publications WHERE bid_notice_id=?",
                Int::class.java,
                noticeId,
            ),
        )

    private fun alertRowCount(
        accountId: Long,
        noticeId: Long,
    ): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM account_bid_notice_alerts WHERE account_id=? AND bid_notice_id=?",
                Int::class.java,
                accountId,
                noticeId,
            ),
        )

    private fun purchaseClassificationCount(noticeId: Long): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_purchase_items WHERE bid_notice_id=? AND deleted_at IS NULL",
                Int::class.java,
                noticeId,
            ),
        )

    private fun at(hour: Int): OffsetDateTime = OffsetDateTime.parse("2026-09-03T${hour.toString().padStart(2, '0')}:00:00+09:00")

    private data class NoticeFixture(
        val id: Long,
        val number: String,
        val bidType: BidType,
    )

    private data class RequirementSnapshot(
        val type: String,
        val firstAttemptedAt: OffsetDateTime,
        val outcome: String,
        val evidenceKind: String,
        val evidenceRunId: Long,
    )
}
