package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemManualCollectionFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditAction
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendCommand
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditEventAppendPort
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditResult
import kr.co.mate.mate_api.application.port.out.adminaudit.AdminAuditTargetType
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemManualCollectionTriggerPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemQueryPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSectionReadQuery
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.BidNoticePurchaseItemSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerPermanentException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.ManualCollectionTriggerTransientException
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemFailure
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemManualCollectionRecord
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemStagingRow
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemDirectPageCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemExternalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionFailCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemManualCollectionInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.command.PurchaseItemSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualTriggerCoordinator
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemManualTriggerTransaction
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemRequestKey
import kr.co.mate.mate_api.application.service.bid.purchaseitem.parser.NaraBidNoticePurchaseItemPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualCollectionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemManualTriggerStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidNoticePurchaseItemPostgresContractTest {
    @MockitoBean
    private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired
    private lateinit var runPort: NaraCollectionRunPort

    @Autowired
    private lateinit var collectionPort: BidNoticePurchaseItemCollectionPort

    @Autowired
    private lateinit var manualPort: BidNoticePurchaseItemManualCollectionPort

    @Autowired
    private lateinit var queryPort: BidNoticePurchaseItemQueryPort

    @Autowired
    private lateinit var sourcePort: BidNoticePurchaseItemSourcePayloadPort

    @Autowired
    private lateinit var snapshotUseCase: BidNoticePurchaseItemTargetSnapshotUseCase

    @Autowired
    private lateinit var manualCreateUseCase: BidNoticePurchaseItemManualCollectionCreateUseCase

    @Autowired
    private lateinit var manualClaimUseCase: BidNoticePurchaseItemManualCollectionClaimUseCase

    @Autowired
    private lateinit var manualCompleteUseCase: BidNoticePurchaseItemManualCollectionCompleteUseCase

    @Autowired
    private lateinit var manualFailureUseCase: BidNoticePurchaseItemManualCollectionFailureUseCase

    @Autowired
    private lateinit var triggerTransaction: BidNoticePurchaseItemManualTriggerTransaction

    @Autowired
    private lateinit var dsl: DSLContext

    @MockitoBean
    private lateinit var manualTriggerPort: BidNoticePurchaseItemManualCollectionTriggerPort

    // 이 테스트는 DB 계약만 검증하며, 실행 차단 정책은 별도 런타임 안전성 테스트에서 검증한다.
    @MockitoBean
    private lateinit var manualCollectionAvailabilityPort: ManualCollectionAvailabilityPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var auditAppendPort: AdminAuditEventAppendPort

    @BeforeEach
    fun cleanDatabase() {
        jdbc.execute("TRUNCATE TABLE admin_audit_events RESTART IDENTITY CASCADE")
        jdbc.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
        jdbc.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("V31은 PURCHASE_ITEM에만 성공 0건인 PARTIALLY_PROCESSED를 허용한다")
    fun migration_allItemsFailedPartialStatus_allowsOnlyPurchaseItem() {
        val runId =
            createRun(
                "partial-count-contract",
                listOf(NaraCollectionRunOperation.PURCHASE_ITEM, NaraCollectionRunOperation.PARTICIPATION_REGION),
            )

        insertJob(runId, "purchase-all-failed", "PURCHASE_ITEM", "PURCHASE_ITEM", "GOODS", "BID_NOTICE_NO", 2, 0, 2)

        assertThatThrownBy {
            insertJob(runId, "region-all-failed", "PARTICIPATION_REGION", "PARTICIPATION_REGION", null, null, 2, 0, 2)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("V33은 PURCHASE_ITEM payload와 operation을 양방향 결합하고 기존 nullable operation은 보존한다")
    fun migration_payloadTypeOperationPair_rejectsMismatch() {
        val runId =
            createRun(
                "job-operation-pair",
                listOf(
                    NaraCollectionRunOperation.BID_NOTICE_LIST,
                    NaraCollectionRunOperation.PARTICIPATION_REGION,
                    NaraCollectionRunOperation.PURCHASE_ITEM,
                ),
            )

        insertJob(null, "legacy-null-operation", "PARTICIPATION_REGION", null, null, null, 1, 1, 0)
        assertThatThrownBy {
            insertJob(runId, "mismatched-pair", "PURCHASE_ITEM", "BID_NOTICE_LIST", "GOODS", "BID_NOTICE_NO", 1, 1, 0)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            insertJob(runId, "reverse-mismatched-pair", "BID_NOTICE_LIST", "PURCHASE_ITEM", "GOODS", "BID_NOTICE_NO", 1, 1, 0)
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("snapshot은 GOODS와 SERVICE를 한 transaction에서 고정하고 동일 재호출만 멱등 허용한다")
    fun snapshot_candidatesAndDuplicate_areAtomicAndImmutable() {
        val runId =
            createRun(
                "automatic-snapshot",
                listOf(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.PURCHASE_ITEM),
            )
        jdbc.update(
            "UPDATE nara_collection_run_operations SET status='COMPLETED', started_at=?, completed_at=? " +
                "WHERE collection_run_id=? AND operation='BID_NOTICE_LIST'",
            AT,
            AT,
            runId,
        )
        val goods = insertNotice("20260807020", AT, "GOODS")
        val service = insertNotice("20260807021", AT, "SERVICE")
        val construction = insertNotice("20260807022", AT, "CONSTRUCTION")
        listOf(goods, service, construction).forEach { noticeId ->
            jdbc.update(
                "INSERT INTO nara_collection_run_notices(collection_run_id,bid_notice_id,bid_ntce_no,bid_ntce_ord) " +
                    "SELECT ?,id,bid_ntce_no,bid_ntce_ord FROM bid_notices WHERE id=?",
                runId,
                noticeId,
            )
        }

        val fresh = snapshotUseCase.create(runId)
        val duplicate = snapshotUseCase.create(runId)

        assertThat(fresh.goodsTargetCount).isEqualTo(1)
        assertThat(fresh.serviceTargetCount).isEqualTo(1)
        assertThat(fresh.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(collectionPort.findTargets(runId, BidType.GOODS).map { it.bidNoticeId }).containsExactly(goods)

        jdbc.update("UPDATE nara_collection_run_notices SET deleted_at=? WHERE collection_run_id=? AND bid_notice_id=?", AT, runId, service)
        assertThatThrownBy { snapshotUseCase.create(runId) }.isInstanceOf(MateException::class.java)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notice_purchase_item_collection_targets WHERE collection_run_id=?",
                Long::class.java,
                runId,
            ),
        ).isEqualTo(2)
    }

    @Test
    @DisplayName("V32는 활성 요청을 공고별 하나로 제한하고 stale token 완료를 거부한다")
    fun manualRequest_activeUniquenessAndTokenFencing_areEnforcedByPostgres() {
        val noticeId = insertNotice("20260807000", AT)
        val first = createManualTarget("manual-first", noticeId)
        val firstToken = UUID.fromString("00000000-0000-0000-0000-000000000061")
        val saved = manualPort.insert(manualInsert("manual-key-1", noticeId, first))
        val submission = submit(saved.requestId, AT)
        val claimed = manualPort.claim(saved.requestId, submission.triggerGeneration, firstToken, AT)!!

        val staleUpdated =
            manualPort.complete(
                PurchaseItemManualCollectionCompleteCommand(
                    claimed.requestId,
                    UUID.fromString("00000000-0000-0000-0000-000000000062"),
                    BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED,
                    AT.plusMinutes(1),
                ),
            )

        assertThat(staleUpdated).isFalse()
        assertThat(manualPort.findByIdForUpdate(claimed.requestId)?.status)
            .isEqualTo(BidNoticePurchaseItemManualCollectionStatus.PROCESSING)

        val second = createManualTarget("manual-second", noticeId)
        assertThatThrownBy { manualPort.insert(manualInsert("manual-key-2", noticeId, second)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("수동 요청 조회는 PENDING과 오래된 PROCESSING만 선별하고 token 조건으로만 상태를 전이한다")
    fun manualRequest_recoveryCandidatesAndTerminalTransitions_areTokenFenced() {
        val firstNotice = insertNotice("20260807010", AT)
        val secondNotice = insertNotice("20260807011", AT)
        val firstTarget = createManualTarget("pending-candidate", firstNotice)
        val secondTarget = createManualTarget("processing-candidate", secondNotice)
        val pending = manualPort.insert(manualInsert("pending-key", firstNotice, firstTarget))
        val processing = manualPort.insert(manualInsert("processing-key", secondNotice, secondTarget))
        val token = UUID.fromString("00000000-0000-0000-0000-000000000071")
        val firstSubmission = submit(processing.requestId, AT.minusHours(1))
        manualPort.claim(processing.requestId, firstSubmission.triggerGeneration, token, AT.minusHours(1))

        assertThat(manualPort.findTriggerCandidateIds(AT, AT.minusMinutes(5), 10)).containsExactly(pending.requestId)
        assertThat(manualPort.findStaleProcessing(AT.minusMinutes(30), 10).map { it.requestId })
            .containsExactly(processing.requestId)
        assertThat(manualPort.recoverPending(processing.requestId, UUID.randomUUID(), AT)).isFalse()
        assertThat(manualPort.recoverPending(processing.requestId, token, AT)).isTrue()
        val recovered = manualPort.findByIdForUpdate(processing.requestId)!!
        assertThat(recovered.triggerGeneration).isEqualTo(2)
        assertThat(recovered.triggerAttemptCount).isZero()
        assertThat(recovered.triggerStatus).isEqualTo(BidNoticePurchaseItemManualTriggerStatus.PENDING)
        assertThat(manualPort.claim(processing.requestId, 1L, token, AT.plusMinutes(1))).isNull()
        val secondSubmission = submit(processing.requestId, AT.plusMinutes(1))
        assertThat(manualPort.claim(processing.requestId, secondSubmission.triggerGeneration, token, AT.plusMinutes(1))).isNotNull
        assertThat(
            manualPort.fail(
                PurchaseItemManualCollectionFailCommand(
                    processing.requestId,
                    UUID.randomUUID(),
                    "TIMEOUT",
                    "stale worker",
                    AT.plusMinutes(2),
                ),
            ),
        ).isFalse()
        assertThat(
            manualPort.complete(
                PurchaseItemManualCollectionCompleteCommand(
                    processing.requestId,
                    token,
                    BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED,
                    AT.plusMinutes(2),
                ),
            ),
        ).isTrue()
        assertThat(manualPort.findActive(secondNotice)).isNull()
    }

    @Test
    @DisplayName("수동 서비스는 생성 멱등성, claim token과 성공·실패 terminal 상태를 PostgreSQL에 일관되게 반영한다")
    fun manualService_endToEnd_preservesIdempotencyAndTerminalOwnership() {
        val noticeId = insertNotice("20260807015", AT)
        val createCommand = BidNoticePurchaseItemManualCollectionCreateCommand("service-idempotency", noticeId, "admin@test", null)

        val created = manualCreateUseCase.create(createCommand)
        val duplicate = manualCreateUseCase.create(createCommand)
        forceSubmitted(created.requestId)
        val claimed = manualClaimUseCase.claim(created.requestId, 1L)

        assertThat(created.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(claimed.claimed).isTrue()
        assertThat(
            claimed.sourceOperation,
        ).isEqualTo(kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticePurchaseItemSourceOperation.GOODS)

        attachProcessedPage(
            requireNotNull(claimed.collectionRunId),
            requireNotNull(claimed.collectionTargetId),
            listOf(Staging("A", 1, "서비스 완료 품목", BigDecimal.ONE, BigDecimal.TEN)),
        )
        val completed =
            manualCompleteUseCase.complete(
                BidNoticePurchaseItemManualCollectionCompleteCommand(created.requestId, requireNotNull(claimed.processingToken)),
            )
        assertThat(completed.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.SUCCEEDED)
        assertThat(manualClaimUseCase.claim(created.requestId, 1L).claimed).isFalse()

        val emptyNoticeId = insertNotice("20260807017", AT)
        val emptyCreated =
            manualCreateUseCase.create(
                BidNoticePurchaseItemManualCollectionCreateCommand("service-no-data", emptyNoticeId, "admin@test", null),
            )
        forceSubmitted(emptyCreated.requestId)
        val emptyClaim = manualClaimUseCase.claim(emptyCreated.requestId, 1L)
        attachProcessedPage(requireNotNull(emptyClaim.collectionRunId), requireNotNull(emptyClaim.collectionTargetId), emptyList())
        val noData =
            manualCompleteUseCase.complete(
                BidNoticePurchaseItemManualCollectionCompleteCommand(emptyCreated.requestId, requireNotNull(emptyClaim.processingToken)),
            )
        assertThat(noData.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.NO_DATA)

        val failedNoticeId = insertNotice("20260807016", AT)
        val failedCreated =
            manualCreateUseCase.create(
                BidNoticePurchaseItemManualCollectionCreateCommand("service-failure", failedNoticeId, "admin@test", null),
            )
        forceSubmitted(failedCreated.requestId)
        val failedClaim = manualClaimUseCase.claim(failedCreated.requestId, 1L)
        val failed =
            manualFailureUseCase.fail(
                BidNoticePurchaseItemManualCollectionFailureCommand(
                    failedCreated.requestId,
                    requireNotNull(failedClaim.processingToken),
                    "NARA_TIMEOUT",
                    "나라장터 응답 시간 초과",
                ),
            )
        assertThat(failed.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.FAILED)
        assertThat(manualPort.findByIdForUpdate(failedCreated.requestId)?.lastErrorCode).isEqualTo("NARA_TIMEOUT")

        assertThatThrownBy {
            manualFailureUseCase.fail(
                BidNoticePurchaseItemManualCollectionFailureCommand(
                    failedCreated.requestId,
                    requireNotNull(failedClaim.processingToken),
                    "bad code",
                    "x",
                ),
            )
        }.isInstanceOf(MateException::class.java)
    }

    @Test
    @DisplayName("조회 어댑터는 현재 공고의 활성 품목만 집계하고 soft-delete를 즉시 제외한다")
    fun query_activeRowsOnly_preservesNoticeIsolationAndNullableSummaryContract() {
        val noticeId = insertNotice("20260807012", AT)
        val otherNoticeId = insertNotice("20260807013", AT)
        val target = createManualTarget("query-active", noticeId)
        attachProcessedPage(
            target.runId,
            target.targetId,
            listOf(Staging("A", 1, "활성 품목", BigDecimal("2"), BigDecimal("100"))),
        )
        complete(target.runId)
        val other = createManualTarget("query-other", otherNoticeId)
        attachProcessedPage(other.runId, other.targetId, listOf(Staging("B", 1, "다른 공고", BigDecimal.ONE, BigDecimal.TEN)))
        complete(other.runId)

        val active = queryPort.find(BidNoticePurchaseItemSectionReadQuery(noticeId, BidType.GOODS, null, 0, 10))!!

        assertThat(active.items.map { it.itemClassificationName }).containsExactly("활성 품목")
        assertThat(active.summary.totalQuantity).isEqualByComparingTo("2")
        assertThat(active.summary.totalAmount).isEqualByComparingTo("200")
        assertThat(collectionPort.findTargets(target.runId, BidType.GOODS).map { it.bidNoticeId }).containsExactly(noticeId)

        jdbc.update("UPDATE bid_notice_purchase_items SET deleted_at=? WHERE bid_notice_id=?", AT.plusHours(1), noticeId)
        val deleted = queryPort.find(BidNoticePurchaseItemSectionReadQuery(noticeId, BidType.GOODS, null, 0, 10))!!
        assertThat(deleted.items).isEmpty()
        assertThat(deleted.totalElements).isZero()
        assertThat(deleted.summary.totalQuantity).isNull()
    }

    @Test
    @DisplayName("선택 분류는 count, summary와 page item 모두에 같은 범위로 적용된다")
    fun query_selectedClassification_scopesCountSummaryAndPage() {
        val noticeId = insertNotice("20260807112", AT)
        val target = createManualTarget("query-classification", noticeId)
        attachProcessedPage(
            target.runId,
            target.targetId,
            listOf(
                Staging("10", 1, "열 번째 분류", BigDecimal("3"), BigDecimal("100")),
                Staging("2", 2, "두 번째 분류 첫 품목", BigDecimal("2"), BigDecimal("40")),
                Staging("2", 1, "두 번째 분류 선행 품목", BigDecimal("1"), BigDecimal("20")),
            ),
        )
        complete(target.runId)

        val selected =
            queryPort.find(BidNoticePurchaseItemSectionReadQuery(noticeId, BidType.GOODS, "2", 0, 1))!!
        val all =
            queryPort.find(BidNoticePurchaseItemSectionReadQuery(noticeId, BidType.GOODS, null, 0, 10))!!

        assertThat(selected.totalElements).isEqualTo(2)
        assertThat(selected.summary.itemCount).isEqualTo(2)
        assertThat(selected.summary.totalQuantity).isEqualByComparingTo("3")
        assertThat(selected.summary.totalAmount).isEqualByComparingTo("100")
        assertThat(selected.items.map { it.itemClassificationName }).containsExactly("두 번째 분류 선행 품목")
        assertThat(all.totalElements).isEqualTo(3)
        assertThat(all.items.map { it.bidClsfcNo }).containsExactly("2", "2", "10")
    }

    @Test
    @DisplayName("source adapter는 원문, staging, item 실패와 target outcome을 함께 저장하고 soft-delete 원문을 숨긴다")
    fun sourcePayload_insertAndFinalize_persistsCanonicalRowsAndFailuresAtomically() {
        val noticeId = insertNotice("20260807014", AT)
        val target = createManualTarget("source-finalize", noticeId)
        val targetRecord = collectionPort.findTargetForUpdate(target.targetId)!!
        val requestKey = BidNoticePurchaseItemRequestKey.page(targetRecord.directRequestKey, 1)
        collectionPort.acceptDirectPage(
            PurchaseItemDirectPageCommand(target.runId, target.targetId, BidType.GOODS, requestKey, 1, 1, AT),
        )
        val jobId = insertJob(target.runId, requestKey, "PURCHASE_ITEM", "PURCHASE_ITEM", "GOODS", "BID_NOTICE_NO", 2, 2, 0)
        val mapper = JsonMapper.builder().build()
        val saved =
            sourcePort.insert(
                PurchaseItemSourcePayloadInsertCommand(
                    jobId,
                    requestKey,
                    "NARA",
                    "getBidPblancListInfoThngPurchsObjPrdct",
                    "MANUAL_REPAIR",
                    mapper.readTree("""{"inqryDiv":"2","pageNo":"1"}"""),
                    mapper.readTree("""{"response":{"body":{"items":{"item":[]}}}}"""),
                    AT,
                    target.runId,
                    BidType.GOODS,
                    NaraBidNoticeQueryType.BID_NOTICE_NO,
                    1,
                    target.targetId,
                    1,
                    2,
                    AT,
                    null,
                ),
            )

        val finalized =
            sourcePort.finalize(
                PurchaseItemFinalizeCommand(
                    saved.id,
                    AT.plusMinutes(1),
                    listOf(
                        PurchaseItemStagingRow(
                            target.targetId,
                            0,
                            "A",
                            1,
                            "class-no",
                            "정상 품목",
                            null,
                            null,
                            null,
                            BigDecimal.ONE,
                            "EA",
                            BigDecimal.TEN,
                            null,
                            null,
                            null,
                            null,
                        ),
                    ),
                    listOf(
                        PurchaseItemFailure(
                            1,
                            target.targetId,
                            "INVALID_QUANTITY",
                            "quantity",
                            "수량이 올바르지 않습니다.",
                            mapper.readTree("""{"quantity":"bad"}"""),
                        ),
                    ),
                    0,
                    target.targetId,
                ),
            )

        assertThat(finalized.succeededCount).isEqualTo(1)
        assertThat(finalized.failedCount).isEqualTo(1)
        assertThat(sourcePort.findByProcessingJobId(jobId)?.requestKey).isEqualTo(requestKey)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notice_purchase_item_staging_rows WHERE source_payload_id=?",
                Long::class.java,
                saved.id,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notice_purchase_item_source_failures WHERE source_payload_id=?",
                Long::class.java,
                saved.id,
            ),
        ).isEqualTo(1)
        jdbc.update("UPDATE bid_notice_purchase_item_source_payloads SET deleted_at=? WHERE id=?", AT.plusHours(1), saved.id)
        assertThat(sourcePort.findByProcessingJobId(jobId)).isNull()
    }

    @Test
    @DisplayName("삭제 공고의 모든 미적용 outcome은 감사 연결을 보존한 NOTICE_DELETED와 SKIPPED로 종결된다")
    fun terminalizeDeletedTargets_allUnappliedOutcomes_preserveAuditRowsAndComplete() {
        val runId = createRun("deleted-unapplied-outcomes", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val pendingNotice = insertNotice("20260807024", AT)
        val sourceNotice = insertNotice("20260807025", AT)
        val failedNotice = insertNotice("20260807026", AT)
        val pendingTarget = insertTarget(runId, pendingNotice)
        val sourceTarget = insertTarget(runId, sourceNotice)
        val failedTarget = insertTarget(runId, failedNotice)

        attachProcessedPage(runId, sourceTarget, listOf(Staging("AUDIT", 1, "감사 품목", BigDecimal.ONE, BigDecimal.TEN)))
        val sourcePayloadId =
            jdbc.queryForObject(
                "SELECT id FROM bid_notice_purchase_item_source_payloads WHERE collection_target_id=?",
                Long::class.java,
                sourceTarget,
            )!!
        val sourceFailureId =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_source_failures
                    (source_payload_id, item_index, collection_target_id, error_code, error_message, raw_item_json)
                VALUES (?, 1, ?, 'AUDIT_FAILURE', '감사 실패', '{}'::jsonb)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                sourcePayloadId,
                sourceTarget,
            )!!
        val failedRecord = collectionPort.findTargetForUpdate(failedTarget)!!
        collectionPort.reportExternalFailure(
            PurchaseItemExternalFailureCommand(
                runId,
                failedTarget,
                failedRecord.directRequestKey,
                "NARA_TIMEOUT",
                "나라장터 호출 시간 초과",
                AT,
            ),
        )
        val externalFailureId =
            jdbc.queryForObject(
                "SELECT external_failure_event_id FROM bid_notice_purchase_item_collection_targets WHERE id=?",
                Long::class.java,
                failedTarget,
            )!!
        jdbc.update(
            "UPDATE bid_notices SET deleted_at=? WHERE id IN (?,?,?)",
            AT.plusMinutes(1),
            pendingNotice,
            sourceNotice,
            failedNotice,
        )

        val completed = complete(runId)

        listOf(pendingTarget, sourceTarget, failedTarget).forEach { targetId ->
            assertThat(targetOutcome(targetId)).isEqualTo("NOTICE_DELETED")
            assertThat(targetApplyResult(targetId)).isEqualTo("SKIPPED")
        }
        assertThat(countWhere("bid_notice_purchase_item_source_payloads", "id=$sourcePayloadId")).isOne()
        assertThat(countWhere("bid_notice_purchase_item_source_failures", "id=$sourceFailureId")).isOne()
        assertThat(countWhere("bid_notice_purchase_item_collection_failure_events", "id=$externalFailureId")).isOne()
        assertThat(
            jdbc.queryForObject(
                "SELECT external_failure_event_id FROM bid_notice_purchase_item_collection_targets WHERE id=?",
                Long::class.java,
                failedTarget,
            ),
        ).isEqualTo(externalFailureId)
        val summary = collectionPort.findSummary(runId)
        assertThat(summary.selectedTargetCount).isEqualTo(3)
        assertThat(summary.sourcePayloadReceivedTargetCount).isZero()
        assertThat(summary.externalCallFailedTargetCount).isZero()
        assertThat(summary.skippedTargetCount).isEqualTo(3)
        assertThat(summary.missingTargetCount).isZero()
        assertThat(completed.operationStatus.name).isEqualTo("COMPLETED")
        listOf(pendingNotice, sourceNotice, failedNotice).forEach { noticeId ->
            assertThat(sectionStatus(noticeId)).isNull()
            assertThat(activeItems(noticeId)).isEmpty()
        }
    }

    @Test
    @DisplayName("삭제 종결은 이미 APPLIED, SUPERSEDED, SKIPPED인 target을 변경하지 않는다")
    fun terminalizeDeletedTargets_appliedSupersededAndSkipped_areUnchanged() {
        val runId = createRun("deleted-applied-targets", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val appliedNotice = insertNotice("20260807027", AT)
        val supersededNotice = insertNotice("20260807028", AT)
        val skippedNotice = insertNotice("20260807029", AT)
        val appliedTarget = insertTarget(runId, appliedNotice)
        val supersededTarget = insertTarget(runId, supersededNotice)
        val skippedTarget = insertTarget(runId, skippedNotice)
        jdbc.update(
            "UPDATE bid_notice_purchase_item_collection_targets SET outcome='SOURCE_RECEIVED', resolved_at=?, apply_result='APPLIED' WHERE id=?",
            AT,
            appliedTarget,
        )
        jdbc.update(
            "UPDATE bid_notice_purchase_item_collection_targets SET outcome='SOURCE_RECEIVED', resolved_at=?, apply_result='SUPERSEDED' WHERE id=?",
            AT,
            supersededTarget,
        )
        jdbc.update(
            "UPDATE bid_notice_purchase_item_collection_targets SET outcome='NOTICE_DELETED', resolved_at=?, apply_result='SKIPPED' WHERE id=?",
            AT,
            skippedTarget,
        )
        jdbc.update(
            "UPDATE bid_notices SET deleted_at=? WHERE id IN (?,?,?)",
            AT.plusMinutes(1),
            appliedNotice,
            supersededNotice,
            skippedNotice,
        )

        assertThat(collectionPort.terminalizeDeletedTargets(runId, AT.plusMinutes(2))).isZero()
        assertThat(targetOutcome(appliedTarget)).isEqualTo("SOURCE_RECEIVED")
        assertThat(targetApplyResult(appliedTarget)).isEqualTo("APPLIED")
        assertThat(targetOutcome(supersededTarget)).isEqualTo("SOURCE_RECEIVED")
        assertThat(targetApplyResult(supersededTarget)).isEqualTo("SUPERSEDED")
        assertThat(targetOutcome(skippedTarget)).isEqualTo("NOTICE_DELETED")
        assertThat(targetApplyResult(skippedTarget)).isEqualTo("SKIPPED")
    }

    @Test
    @DisplayName("V35 target CHECK와 OPEN failure partial index가 PostgreSQL에 적용된다")
    fun migration_v35_targetLifecycleAndOpenFailureIndex_areEnforced() {
        val runId = createRun("v35-target-contract", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val targetId = insertTarget(runId, insertNotice("20260807023", AT))

        assertThatThrownBy {
            jdbc.update(
                "UPDATE bid_notice_purchase_item_collection_targets SET outcome='PENDING', apply_result='APPLIED' WHERE id=?",
                targetId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE bid_notice_purchase_item_collection_targets SET outcome='SOURCE_RECEIVED', resolved_at=?, apply_result='SKIPPED' WHERE id=?",
                AT,
                targetId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE bid_notice_purchase_item_collection_targets SET outcome='EXTERNAL_FAILED', resolved_at=? WHERE id=?",
                AT,
                targetId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "UPDATE bid_notice_purchase_item_collection_targets SET outcome='NOTICE_DELETED', resolved_at=? WHERE id=?",
                AT,
                targetId,
            )
        }.isInstanceOf(DataIntegrityViolationException::class.java)

        val predicate =
            jdbc.queryForObject(
                """
                SELECT pg_get_expr(i.indpred, i.indrelid)
                FROM pg_index i
                JOIN pg_class index_class ON index_class.oid=i.indexrelid
                WHERE index_class.relname='idx_bn_purchase_failure_open_target'
                """.trimIndent(),
                String::class.java,
            )
        assertThat(predicate).contains("resolution_status", "OPEN")
    }

    @Test
    @DisplayName("source와 failure callback이 공고 삭제와 경합해도 기존 목록을 보존하고 missing 없이 완료된다")
    fun callbacks_racingNoticeDeletion_preserveCurrentSectionAndCompleteWithoutMissing() {
        val sourceNotice = insertNotice("20260807040", AT)
        val failureNotice = insertNotice("20260807041", AT)
        seedCurrentItem("race-source-baseline", sourceNotice, Staging("BASE-S", 1, "기존 원문 품목", BigDecimal.ONE, BigDecimal.TEN))
        seedCurrentItem("race-failure-baseline", failureNotice, Staging("BASE-F", 1, "기존 실패 품목", BigDecimal.TEN, BigDecimal.ONE))
        val beforeItems = mapOf(sourceNotice to activeItems(sourceNotice), failureNotice to activeItems(failureNotice))
        val beforeSections = mapOf(sourceNotice to sectionStatus(sourceNotice), failureNotice to sectionStatus(failureNotice))

        val runId = createRun("callbacks-delete-race", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val sourceTarget = insertTarget(runId, sourceNotice)
        val failureTarget = insertTarget(runId, failureNotice)
        val sourceRecord = collectionPort.findTargetForUpdate(sourceTarget)!!
        val requestKey = BidNoticePurchaseItemRequestKey.page(sourceRecord.directRequestKey, 1)
        collectionPort.acceptDirectPage(
            PurchaseItemDirectPageCommand(runId, sourceTarget, BidType.GOODS, requestKey, 1, 1, AT),
        )
        val jobId = insertJob(runId, requestKey, "PURCHASE_ITEM", "PURCHASE_ITEM", "GOODS", "BID_NOTICE_NO", 1, 1, 0)
        val mapper = JsonMapper.builder().build()
        val source =
            sourcePort.insert(
                PurchaseItemSourcePayloadInsertCommand(
                    jobId,
                    requestKey,
                    "NARA",
                    "getBidPblancListInfoThngPurchsObjPrdct",
                    "MANUAL_REPAIR",
                    mapper.readTree("""{"inqryDiv":"2","pageNo":"1"}"""),
                    mapper.readTree("""{"response":{"body":{"items":{"item":[]}}}}"""),
                    AT,
                    runId,
                    BidType.GOODS,
                    NaraBidNoticeQueryType.BID_NOTICE_NO,
                    1,
                    sourceTarget,
                    1,
                    1,
                    AT,
                    null,
                ),
            )
        val finalizeCommand =
            PurchaseItemFinalizeCommand(
                source.id,
                AT.plusMinutes(1),
                listOf(
                    PurchaseItemStagingRow(
                        sourceTarget,
                        0,
                        "NEW-S",
                        1,
                        null,
                        "삭제 경합 신규 품목",
                        null,
                        null,
                        null,
                        BigDecimal.ONE,
                        "EA",
                        BigDecimal.TEN,
                        null,
                        null,
                        null,
                        null,
                    ),
                ),
                emptyList(),
                0,
                sourceTarget,
            )
        val failureRecord = collectionPort.findTargetForUpdate(failureTarget)!!
        val failureCommand =
            PurchaseItemExternalFailureCommand(
                runId,
                failureTarget,
                failureRecord.directRequestKey,
                "RACE_EXTERNAL_FAILURE",
                "삭제와 경합한 외부 실패",
                AT.plusMinutes(1),
            )
        val transactionsStarted = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val callbackFuture =
                executor.submit(
                    Callable {
                        TransactionTemplate(transactionManager).executeWithoutResult {
                            transactionsStarted.countDown()
                            check(start.await(2, TimeUnit.SECONDS))
                            sourcePort.finalize(finalizeCommand)
                            collectionPort.reportExternalFailure(failureCommand)
                        }
                    },
                )
            val deleteFuture =
                executor.submit(
                    Callable {
                        TransactionTemplate(transactionManager).executeWithoutResult {
                            transactionsStarted.countDown()
                            check(start.await(2, TimeUnit.SECONDS))
                            jdbc.update(
                                "UPDATE bid_notices SET deleted_at=? WHERE id IN (?,?)",
                                AT.plusMinutes(2),
                                sourceNotice,
                                failureNotice,
                            )
                        }
                    },
                )
            assertThat(transactionsStarted.await(2, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            callbackFuture.get(5, TimeUnit.SECONDS)
            deleteFuture.get(5, TimeUnit.SECONDS)
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(2, TimeUnit.SECONDS)).isTrue()
        }

        assertThat(complete(runId).operationStatus.name).isEqualTo("COMPLETED")
        val summary = collectionPort.findSummary(runId)
        assertThat(summary.selectedTargetCount).isEqualTo(2)
        assertThat(summary.skippedTargetCount).isEqualTo(2)
        assertThat(summary.missingTargetCount).isZero()
        assertThat(targetOutcome(sourceTarget)).isEqualTo("NOTICE_DELETED")
        assertThat(targetOutcome(failureTarget)).isEqualTo("NOTICE_DELETED")
        assertThat(countWhere("bid_notice_purchase_item_source_payloads", "id=${source.id}")).isOne()
        assertThat(countWhere("bid_notice_purchase_item_collection_failure_events", "target_id=$failureTarget")).isOne()
        assertThat(activeItems(sourceNotice)).isEqualTo(beforeItems[sourceNotice])
        assertThat(activeItems(failureNotice)).isEqualTo(beforeItems[failureNotice])
        assertThat(sectionStatus(sourceNotice)).isEqualTo(beforeSections[sourceNotice])
        assertThat(sectionStatus(failureNotice)).isEqualTo(beforeSections[failureNotice])
    }

    @Test
    @DisplayName("미해결 조회는 snapshot 공고 삭제를 NOTICE_DELETED와 SKIPPED로 종결한다")
    fun findUnresolved_terminalizesDeletedSnapshotTarget() {
        val runId = createRun("unresolved-main", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val otherRunId = createRun("unresolved-other", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val firstNotice = insertNotice("20260807030", AT)
        val deletedTargetNotice = insertNotice("20260807031", AT, "SERVICE")
        val deletedNotice = insertNotice("20260807032", AT)
        val otherNotice = insertNotice("20260807033", AT)
        val firstTarget = insertTarget(runId, firstNotice)
        val deletedTarget = insertTarget(runId, deletedTargetNotice)
        val pendingDeletedTarget = insertTarget(runId, deletedNotice)
        insertTarget(otherRunId, otherNotice)
        jdbc.update(
            "UPDATE bid_notice_purchase_item_collection_targets SET outcome='SOURCE_RECEIVED', resolved_at=? WHERE id=?",
            AT,
            deletedTarget,
        )
        jdbc.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", AT, deletedNotice)

        val result = collectionPort.findUnresolved(runId, 2)

        assertThat(result.map { it.targetId }).containsExactly(firstTarget)
        assertThat(result.map { it.bidNoticeId }).containsExactly(firstNotice)
        assertThat(result.first().bidNtceNo).isEqualTo("20260807030")
        assertThat(result.first().bidNtceOrd).isEqualTo("00")
        assertThat(result.first().businessType).isEqualTo(BidType.GOODS)
        assertThat(result.first().directRequestKey)
            .isEqualTo("purchase-item:run=$runId:notice=$firstNotice:business=GOODS")
        assertThat(targetOutcome(pendingDeletedTarget)).isEqualTo("NOTICE_DELETED")
        assertThat(targetApplyResult(pendingDeletedTarget)).isEqualTo("SKIPPED")
        assertThat(sectionStatus(deletedNotice)).isNull()
        assertThat(activeItems(deletedNotice)).isEmpty()
    }

    @Test
    @DisplayName("미해결 조회 뒤 삭제된 공고는 complete 재검사에서 SKIPPED로 종결된다")
    fun complete_deleteAfterUnresolved_terminalizesWithoutChangingSection() {
        val runId = createRun("delete-between-unresolved-complete", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val noticeId = insertNotice("20260807034", AT)
        val targetId = insertTarget(runId, noticeId)
        assertThat(collectionPort.findUnresolved(runId, 2).map { it.targetId }).containsExactly(targetId)

        jdbc.update("UPDATE bid_notices SET deleted_at=? WHERE id=?", AT, noticeId)
        val completed = complete(runId)

        assertThat(completed.operationStatus.name).isEqualTo("COMPLETED")
        assertThat(targetOutcome(targetId)).isEqualTo("NOTICE_DELETED")
        assertThat(targetApplyResult(targetId)).isEqualTo("SKIPPED")
        assertThat(sectionStatus(noticeId)).isNull()
        assertThat(activeItems(noticeId)).isEmpty()
    }

    @Test
    @DisplayName("동시 complete와 failure는 PostgreSQL 잠금을 통과해 하나의 terminal 상태로 수렴한다")
    fun manualTerminalCallbacks_concurrently_finishWithoutDeadlock() {
        val saved = insertManualRequest("manual-terminal-race", "20260807035")
        val target = TargetContext(saved.collectionRunId, saved.collectionTargetId)
        forceSubmitted(saved.requestId)
        val token = UUID.fromString("00000000-0000-0000-0000-000000000099")
        manualPort.claim(saved.requestId, 1L, token, AT)
        attachProcessedPage(target.runId, target.targetId, listOf(Staging("A", 1, "경합 품목", BigDecimal.ONE, BigDecimal.TEN)))
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val complete =
                executor.submit(
                    Callable {
                        ready.countDown()
                        start.await(2, TimeUnit.SECONDS)
                        manualCompleteUseCase.complete(BidNoticePurchaseItemManualCollectionCompleteCommand(saved.requestId, token))
                    },
                )
            val failure =
                executor.submit(
                    Callable {
                        ready.countDown()
                        start.await(2, TimeUnit.SECONDS)
                        manualFailureUseCase.fail(
                            BidNoticePurchaseItemManualCollectionFailureCommand(saved.requestId, token, "RACE_FAILURE", "동시 terminal 경합"),
                        )
                    },
                )
            assertThat(ready.await(2, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            val outcomes =
                listOf(
                    runCatching { complete.get(5, TimeUnit.SECONDS) },
                    runCatching { failure.get(5, TimeUnit.SECONDS) },
                )
            val result = outcomes.single { it.isSuccess }.getOrThrow()
            val executionException = outcomes.single { it.isFailure }.exceptionOrNull()
            assertThat(executionException).isInstanceOf(ExecutionException::class.java)
            assertThat(executionException?.cause)
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                }
            assertThat(result.duplicate).isFalse()
            val persisted = manualPort.findByIdForUpdate(saved.requestId)!!
            assertThat(persisted.status).isEqualTo(result.status)
            assertThat(persisted.completedAt).isNotNull()
            assertThat(operationStatus(target.runId)).isEqualTo(result.operationStatus.name)
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(2, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    @DisplayName("Airflow 호출은 SUBMITTING commit 뒤 실행되고 transient와 permanent가 다른 DB 상태로 전이된다")
    fun triggerSubmission_externalCallOutsideTransaction_persistsClassifiedTransitions() {
        val success = insertManualRequest("trigger-success", "20260807036")
        val observedAttempt = AtomicInteger()
        val successCoordinator =
            BidNoticePurchaseItemManualTriggerCoordinator(
                triggerTransaction,
                BidNoticePurchaseItemManualCollectionTriggerPort { requestId, generation ->
                    val state = manualPort.findByIdForUpdate(requestId)!!
                    assertThat(state.triggerStatus).isEqualTo(BidNoticePurchaseItemManualTriggerStatus.SUBMITTING)
                    assertThat(state.triggerGeneration).isEqualTo(generation)
                    observedAttempt.set(state.triggerAttemptCount)
                },
                FIXED_CLOCK,
            )
        assertThat(successCoordinator.submit(success.requestId)).isTrue()
        assertThat(observedAttempt).hasValue(1)
        assertThat(manualPort.findByIdForUpdate(success.requestId)?.triggerStatus)
            .isEqualTo(BidNoticePurchaseItemManualTriggerStatus.SUBMITTED)

        val transient = insertManualRequest("trigger-transient", "20260807037")
        val transientCoordinator =
            BidNoticePurchaseItemManualTriggerCoordinator(
                triggerTransaction,
                BidNoticePurchaseItemManualCollectionTriggerPort { _, _ ->
                    throw ManualCollectionTriggerTransientException("temporary", RuntimeException("timeout"))
                },
                FIXED_CLOCK,
            )
        assertThat(transientCoordinator.submit(transient.requestId)).isTrue()
        val retry = manualPort.findByIdForUpdate(transient.requestId)!!
        assertThat(retry.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.PENDING)
        assertThat(retry.triggerStatus).isEqualTo(BidNoticePurchaseItemManualTriggerStatus.PENDING)
        assertThat(retry.triggerGeneration).isEqualTo(1L)
        assertThat(retry.triggerAttemptCount).isEqualTo(1)
        assertThat(retry.nextRetryAt).isEqualTo(AT.plusMinutes(1))

        val permanent = insertManualRequest("trigger-permanent", "20260807038")
        val permanentCoordinator =
            BidNoticePurchaseItemManualTriggerCoordinator(
                triggerTransaction,
                BidNoticePurchaseItemManualCollectionTriggerPort { _, _ ->
                    throw ManualCollectionTriggerPermanentException(400, "rejected", RuntimeException("bad request"))
                },
                FIXED_CLOCK,
            )
        assertThat(permanentCoordinator.submit(permanent.requestId)).isTrue()
        val failed = manualPort.findByIdForUpdate(permanent.requestId)!!
        assertThat(failed.status).isEqualTo(BidNoticePurchaseItemManualCollectionStatus.FAILED)
        assertThat(failed.triggerStatus).isEqualTo(BidNoticePurchaseItemManualTriggerStatus.PERMANENT_FAILED)
        assertThat(operationStatus(permanent.collectionRunId)).isEqualTo("FAILED")
    }

    @Test
    @DisplayName("같은 버전의 큰 target은 전체 목록을 교체하고 오래된 버전은 되돌리지 못한다")
    fun complete_sameVersionThenOlder_preservesPriorityAndWholeSet() {
        val version = OffsetDateTime.parse("2026-08-07T09:00:00+09:00")
        val noticeId = insertNotice("20260807001", version)
        val first = createManualTarget("first", noticeId)
        attachProcessedPage(first.runId, first.targetId, listOf(Staging("A", 1, "노트북", BigDecimal("2"), BigDecimal("100"))))

        complete(first.runId)

        assertThat(activeItems(noticeId)).containsExactly("A:1:노트북")
        assertThat(sectionStatus(noticeId)).isEqualTo("HAS_ROWS")

        val second = createManualTarget("same-version-later", noticeId)
        attachProcessedPage(second.runId, second.targetId, emptyList())
        complete(second.runId)

        assertThat(activeItems(noticeId)).isEmpty()
        assertThat(sectionStatus(noticeId)).isEqualTo("NO_ROWS")

        jdbc.update("UPDATE bid_notices SET source_version_at = ? WHERE id = ?", version.minusDays(1), noticeId)
        val older = createManualTarget("older-version", noticeId)
        attachProcessedPage(older.runId, older.targetId, listOf(Staging("B", 1, "과거 품목", BigDecimal.ONE, BigDecimal.TEN)))
        complete(older.runId)

        assertThat(activeItems(noticeId)).isEmpty()
        assertThat(sectionStatus(noticeId)).isEqualTo("NO_ROWS")
        assertThat(targetApplyResult(older.targetId)).isEqualTo("SUPERSEDED")
    }

    @Test
    @DisplayName("더 최신 target의 같은 source key는 기존 활성 품목을 중복 없이 update한다")
    fun complete_newerSameKey_updatesCurrentItemWithoutDuplicate() {
        val noticeId = insertNotice("20260807039", AT)
        val first = createManualTarget("update-current-first", noticeId)
        attachProcessedPage(first.runId, first.targetId, listOf(Staging("A", 1, "변경 전", BigDecimal.ONE, BigDecimal.TEN)))
        complete(first.runId)

        jdbc.update("UPDATE bid_notices SET source_version_at=source_version_at + interval '1 hour' WHERE id=?", noticeId)
        val second = createManualTarget("update-current-second", noticeId)
        attachProcessedPage(second.runId, second.targetId, listOf(Staging("A", 1, "변경 후", BigDecimal("2"), BigDecimal("20"))))
        complete(second.runId)

        assertThat(activeItems(noticeId)).containsExactly("A:1:변경 후")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM bid_notice_purchase_items WHERE bid_notice_id=?",
                Int::class.java,
                noticeId,
            ),
        ).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT last_target_id FROM bid_notice_purchase_items WHERE bid_notice_id=? AND deleted_at IS NULL",
                Long::class.java,
                noticeId,
            ),
        ).isEqualTo(second.targetId)
    }

    @Test
    @DisplayName("외부 실패는 마지막 정상 목록을 보존하고 FETCH_FAILED만 기록한다")
    fun complete_externalFailure_retainsLastSuccessfulItems() {
        val noticeId = insertNotice("20260807002", OffsetDateTime.parse("2026-08-07T09:00:00+09:00"))
        val success = createManualTarget("success", noticeId)
        attachProcessedPage(success.runId, success.targetId, listOf(Staging("A", 1, "보존 품목", BigDecimal.ONE, BigDecimal.TEN)))
        complete(success.runId)

        jdbc.update("UPDATE bid_notices SET source_version_at = source_version_at + interval '1 hour' WHERE id = ?", noticeId)
        val failed = createManualTarget("failed", noticeId)
        val failureId =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_collection_failure_events
                    (target_id, direct_request_key, error_code, error_message, failed_at)
                SELECT id, direct_request_key, 'NARA_TIMEOUT', 'timeout', ?
                FROM bid_notice_purchase_item_collection_targets WHERE id = ?
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                AT,
                failed.targetId,
            )!!
        jdbc.update(
            "UPDATE bid_notice_purchase_item_collection_targets SET outcome='EXTERNAL_FAILED', external_failure_event_id=?, resolved_at=? WHERE id=?",
            failureId,
            AT,
            failed.targetId,
        )

        complete(failed.runId)

        assertThat(activeItems(noticeId)).containsExactly("A:1:보존 품목")
        assertThat(sectionStatus(noticeId)).isEqualTo("FETCH_FAILED")
        assertThat(targetApplyResult(failed.targetId)).isEqualTo("FAILED_RETAINED")
    }

    @Test
    @DisplayName("한 target의 중복 source key 값이 충돌하면 complete 전체가 rollback된다")
    fun complete_conflictingCanonicalRows_rollsBackAllTargets() {
        val firstNotice = insertNotice("20260807003", AT)
        val secondNotice = insertNotice("20260807004", AT)
        val runId = createRun("atomic-rollback", listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val firstTarget = insertTarget(runId, firstNotice)
        val secondTarget = insertTarget(runId, secondNotice)
        jdbc.update("UPDATE nara_collection_run_operations SET status='RUNNING', started_at=? WHERE collection_run_id=?", AT, runId)
        attachProcessedPage(runId, firstTarget, listOf(Staging("A", 1, "첫 품목", BigDecimal.ONE, BigDecimal.TEN)))
        attachProcessedPage(
            runId,
            secondTarget,
            listOf(
                Staging("B", 1, "서로 다른 값 1", BigDecimal.ONE, BigDecimal.TEN),
                Staging("B", 1, "서로 다른 값 2", BigDecimal.ONE, BigDecimal.TEN),
            ),
        )

        assertThatThrownBy { complete(runId) }.isInstanceOf(RuntimeException::class.java)

        assertThat(activeItems(firstNotice)).isEmpty()
        assertThat(sectionStatus(firstNotice)).isNull()
        assertThat(operationStatus(runId)).isEqualTo("RUNNING")
    }

    @Test
    @DisplayName("1000 target은 고정 수의 jOOQ 실행으로 전체 목록과 상태를 일괄 반영한다")
    fun complete_oneThousandTargets_usesBoundedDatabaseExecutions() {
        val batch = prepareBatchRun("batch-1000-success", 1000)
        val executions = AtomicInteger()
        val previous = dsl.configuration().executeListenerProviders()
        dsl.configuration().set(
            DefaultExecuteListenerProvider(
                object : ExecuteListener {
                    override fun executeStart(ctx: ExecuteContext) {
                        executions.incrementAndGet()
                    }
                },
            ),
        )
        try {
            val result = complete(batch.runId)

            assertThat(result.operationStatus.name).isEqualTo("COMPLETED")
            val operation =
                jdbc.queryForMap(
                    "SELECT total_count, fetched_count FROM nara_collection_run_operations " +
                        "WHERE collection_run_id=? AND operation='PURCHASE_ITEM'",
                    batch.runId,
                )
            assertThat(operation["total_count"]).isEqualTo(1000)
            assertThat(operation["fetched_count"]).isEqualTo(1000)
            assertThat(countWhere("bid_notice_purchase_items", "deleted_at IS NULL")).isEqualTo(1000)
            assertThat(countWhere("bid_notice_purchase_item_section_states", "status='HAS_ROWS'")).isEqualTo(1000)
            assertThat(countWhere("bid_notice_purchase_item_collection_targets", "apply_result='APPLIED'")).isEqualTo(1000)
            assertThat(executions.get()).isLessThan(50)
        } finally {
            dsl.configuration().set(*previous)
        }
    }

    @Test
    @DisplayName("1000 target의 후반 section batch 실패는 모든 적용 결과와 operation을 rollback한다")
    fun complete_oneThousandTargets_lateBatchFailureRollsBackEverything() {
        val batch = prepareBatchRun("batch-1000-rollback", 1000)
        val rejectedNoticeId = batch.noticeIds.last()
        jdbc.execute(
            """
            CREATE OR REPLACE FUNCTION reject_purchase_item_section_for_test() RETURNS trigger AS ${'$'}${'$'}
            BEGIN
                IF NEW.bid_notice_id = $rejectedNoticeId THEN
                    RAISE EXCEPTION 'forced late section batch failure';
                END IF;
                RETURN NEW;
            END;
            ${'$'}${'$'} LANGUAGE plpgsql
            """.trimIndent(),
        )
        jdbc.execute(
            """
            CREATE TRIGGER reject_purchase_item_section_for_test
            BEFORE INSERT OR UPDATE ON bid_notice_purchase_item_section_states
            FOR EACH ROW EXECUTE FUNCTION reject_purchase_item_section_for_test()
            """.trimIndent(),
        )
        try {
            assertThatThrownBy { complete(batch.runId) }.isInstanceOf(RuntimeException::class.java)

            assertThat(countWhere("bid_notice_purchase_items", "deleted_at IS NULL")).isZero()
            assertThat(countWhere("bid_notice_purchase_item_section_states", "TRUE")).isZero()
            assertThat(countWhere("bid_notice_purchase_item_collection_targets", "apply_result <> 'PENDING'")).isZero()
            assertThat(operationStatus(batch.runId)).isEqualTo("PENDING")
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS reject_purchase_item_section_for_test ON bid_notice_purchase_item_section_states")
            jdbc.execute("DROP FUNCTION IF EXISTS reject_purchase_item_section_for_test()")
        }
    }

    @Test
    @DisplayName("긴 규격은 파싱부터 중간 저장과 최종 조회까지 보존되고 갱신·재처리해도 중복되지 않는다")
    fun complete_longSpecifications_preservesRoundTripAndUpdates() {
        val noticeId = insertNotice("MAT279-SPEC", AT)
        val specifications = listOf("x".repeat(2000), "y".repeat(2001), "z".repeat(2791), "규격 日本語 café 🔧\n".repeat(300).trim())
        val rounds = listOf(specifications, specifications.map { "$it 변경" })
        rounds.forEachIndexed { round, expected ->
            val target = createManualTarget("specification-$round", noticeId)
            val record = collectionPort.findTargetForUpdate(target.targetId)!!
            val requestKey = BidNoticePurchaseItemRequestKey.page(record.directRequestKey, 1)
            collectionPort.acceptDirectPage(
                PurchaseItemDirectPageCommand(target.runId, target.targetId, BidType.GOODS, requestKey, 1, 1, AT),
            )
            val mapper = JsonMapper.builder().build()
            val items = mapper.createArrayNode()
            expected.forEachIndexed { index, specification ->
                items.add(
                    mapper
                        .createObjectNode()
                        .put("bidNtceNo", record.bidNtceNo)
                        .put("bidNtceOrd", record.bidNtceOrd)
                        .put("bidClsfcNo", "A")
                        .put("prdctSno", index + 1)
                        .put("prdctSpecNm", "  $specification  "),
                )
            }
            val payload = mapper.readTree("""{"response":{"body":{"items":{"item":$items}}}}""")
            val parsed =
                NaraBidNoticePurchaseItemPayloadParser().parse(
                    payload,
                    BidType.GOODS,
                    NaraBidNoticeQueryType.BID_NOTICE_NO,
                    listOf(record),
                    target.targetId,
                )
            assertThat(parsed.failures).isEmpty()
            assertThat(parsed.rows.map { it.specification }).containsExactlyElementsOf(expected)
            val jobId = insertJob(target.runId, requestKey, "PURCHASE_ITEM", "PURCHASE_ITEM", "GOODS", "BID_NOTICE_NO", 4, 4, 0)
            val saved =
                sourcePort.insert(
                    PurchaseItemSourcePayloadInsertCommand(
                        jobId,
                        requestKey,
                        "NARA",
                        "getBidPblancListInfoThngPurchsObjPrdct",
                        "MANUAL_REPAIR",
                        mapper.readTree("{}"),
                        payload,
                        AT,
                        target.runId,
                        BidType.GOODS,
                        NaraBidNoticeQueryType.BID_NOTICE_NO,
                        1,
                        target.targetId,
                        1,
                        4,
                        AT,
                        null,
                    ),
                )
            val command = PurchaseItemFinalizeCommand(saved.id, AT.plusMinutes(1), parsed.rows, emptyList(), 0, target.targetId)
            repeat(2) {
                assertThat(sourcePort.finalize(command).succeededCount).isEqualTo(4)
            }
            assertThat(
                jdbc.queryForList(
                    "SELECT specification FROM bid_notice_purchase_item_staging_rows WHERE source_payload_id=? ORDER BY source_item_index",
                    String::class.java,
                    saved.id,
                ),
            ).containsExactlyElementsOf(expected)
            complete(target.runId)
            complete(target.runId)
            assertThat(sourcePort.findByProcessingJobId(jobId)?.payloadJson).isEqualTo(payload)
            val section = queryPort.find(BidNoticePurchaseItemSectionReadQuery(noticeId, BidType.GOODS, null, 0, 10))!!
            assertThat(section.totalElements).isEqualTo(4)
            assertThat(section.items.map { it.specification }).containsExactlyElementsOf(expected)
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM bid_notice_purchase_items WHERE bid_notice_id=?", Int::class.java, noticeId),
            ).isEqualTo(4)
            jdbc.update("UPDATE bid_notices SET source_version_at=source_version_at + interval '1 hour' WHERE id=?", noticeId)
        }
    }

    private fun createManualTarget(
        key: String,
        noticeId: Long,
    ): TargetContext {
        val runId = createRun(key, listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val target = collectionPort.createManualTarget(runId, noticeId, AT)
        return TargetContext(runId, target.id)
    }

    private fun insertManualRequest(
        key: String,
        noticeNo: String,
    ): PurchaseItemManualCollectionRecord {
        val noticeId = insertNotice(noticeNo, AT)
        val target = createManualTarget(key, noticeId)
        val saved = manualPort.insert(manualInsert(key, noticeId, target))
        auditAppendPort.append(
            AdminAuditEventAppendCommand(
                action = AdminAuditAction.RECOLLECT_PURCHASE_ITEMS,
                commandId = saved.manualExecutionId,
                targetType = AdminAuditTargetType.BID_NOTICE,
                targetId = saved.bidNoticeId,
                actorPrincipal = saved.requestedByPrincipal,
                actorOperatorId = saved.requestedByOperatorId,
                result = AdminAuditResult.ACCEPTED,
                safeSummary = "구매품목 수동 재수집 요청이 접수되었습니다.",
                errorCode = null,
                occurredAt = saved.createdAt,
                createdAt = saved.createdAt,
            ),
        )
        return saved
    }

    private fun seedCurrentItem(
        key: String,
        noticeId: Long,
        item: Staging,
    ) {
        val runId = createRun(key, listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val targetId = insertTarget(runId, noticeId)
        attachProcessedPage(runId, targetId, listOf(item))
        assertThat(complete(runId).operationStatus.name).isEqualTo("COMPLETED")
    }

    private fun prepareBatchRun(
        key: String,
        size: Int,
    ): BatchContext {
        val runId = createRun(key, listOf(NaraCollectionRunOperation.PURCHASE_ITEM))
        val prefix = "B${runId.toString().padStart(4, '0')}"
        jdbc.update(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, source_version_at)
            SELECT ? || lpad(gs::text, 8, '0'), '00', 'batch notice ' || gs, 'GOODS', 'NORMAL', ?
            FROM generate_series(1, ?) gs
            """.trimIndent(),
            prefix,
            AT,
            size,
        )
        val noticeIds =
            jdbc.queryForList(
                "SELECT id FROM bid_notices WHERE bid_ntce_no LIKE ? ORDER BY id",
                Long::class.java,
                "$prefix%",
            )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_collection_targets
                (collection_run_id, bid_notice_id, business_type, selected_source_version_at, direct_request_key)
            SELECT ?, id, 'GOODS', source_version_at, 'purchase-item:run=' || ? || ':notice=' || id || ':business=GOODS'
            FROM bid_notices WHERE bid_ntce_no LIKE ? ORDER BY id
            """.trimIndent(),
            runId,
            runId,
            "$prefix%",
        )
        jdbc.update(
            """
            INSERT INTO nara_source_payload_processing_jobs
                (payload_type, request_key, collection_run_id, collection_operation, business_type, query_type, page_no,
                 status, item_count, succeeded_item_count, failed_item_count, excluded_item_count, processed_at)
            SELECT 'PURCHASE_ITEM', 'batch-job-' || id, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1,
                   'PROCESSED', 1, 1, 0, 0, ?
            FROM bid_notice_purchase_item_collection_targets WHERE collection_run_id=? ORDER BY id
            """.trimIndent(),
            runId,
            AT,
            runId,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_source_payloads
                (processing_job_id, request_key, source, source_operation, collection_mode, request_params, payload_json,
                 fetched_at, collection_run_id, collection_operation, business_type, query_type, page_no,
                 collection_target_id, target_page_count, item_count)
            SELECT j.id, j.request_key, 'NARA', 'getBidPblancListInfoThngPurchsObjPrdct', 'MANUAL_REPAIR', '{}'::jsonb, '{}'::jsonb,
                   ?, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', 1, t.id, 1, 1
            FROM nara_source_payload_processing_jobs j
            JOIN bid_notice_purchase_item_collection_targets t ON j.request_key = 'batch-job-' || t.id
            WHERE t.collection_run_id=? ORDER BY t.id
            """.trimIndent(),
            AT,
            runId,
            runId,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_target_payloads(target_id, source_payload_id)
            SELECT collection_target_id, id FROM bid_notice_purchase_item_source_payloads
            WHERE collection_run_id=? ORDER BY collection_target_id
            """.trimIndent(),
            runId,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_purchase_item_staging_rows
                (target_id, source_payload_id, source_item_index, bid_clsfc_no, product_sequence_no, item_classification_name)
            SELECT collection_target_id, id, 0, 'BATCH', 1, 'batch item'
            FROM bid_notice_purchase_item_source_payloads WHERE collection_run_id=? ORDER BY collection_target_id
            """.trimIndent(),
            runId,
        )
        jdbc.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET expected_direct_payload_count=1, outcome='SOURCE_RECEIVED', resolved_at=?, updated_at=?
            WHERE collection_run_id=?
            """.trimIndent(),
            AT,
            AT,
            runId,
        )
        return BatchContext(runId, noticeIds)
    }

    private fun countWhere(
        table: String,
        condition: String,
    ): Int = jdbc.queryForObject("SELECT count(*) FROM $table WHERE $condition", Int::class.java)!!

    private fun createRun(
        key: String,
        operations: List<NaraCollectionRunOperation>,
    ): Long =
        runPort
            .saveIfAbsent(
                NaraCollectionRunSaveCommand(
                    "NARA:TEST:$key",
                    NaraCollectionMode.MANUAL_REPAIR,
                    AT,
                    AT,
                    operations,
                    AT,
                ),
            ).collectionRunId

    private fun manualInsert(
        key: String,
        noticeId: Long,
        target: TargetContext,
    ) = PurchaseItemManualCollectionInsertCommand(
        UUID.nameUUIDFromBytes(key.toByteArray()),
        key,
        noticeId,
        BidType.GOODS,
        target.runId,
        target.targetId,
        "admin@test",
        null,
        AT,
    )

    private fun submit(
        requestId: Long,
        at: OffsetDateTime,
    ) = manualPort
        .claimTriggerSubmission(requestId, UUID.randomUUID(), at, at.minusMinutes(5))!!
        .also { assertThat(manualPort.markTriggerSubmitted(it, at)).isTrue() }

    private fun forceSubmitted(requestId: Long) {
        jdbc.update(
            "UPDATE bid_notice_purchase_item_manual_collection_requests " +
                "SET trigger_status='SUBMITTED', trigger_attempt_count=GREATEST(trigger_attempt_count,1), " +
                "trigger_submission_token=NULL, trigger_submission_started_at=NULL, next_retry_at=NULL WHERE id=?",
            requestId,
        )
    }

    private fun insertNotice(
        no: String,
        version: OffsetDateTime,
        bidType: String = "GOODS",
    ): Long {
        val noticeId =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, source_version_at)
                VALUES (?, '00', '테스트 공고', ?, 'NORMAL', ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                no,
                bidType,
                version,
            )!!
        val requirementTypes =
            if (bidType == "CONSTRUCTION") {
                listOf("LICENSE_LIMIT", "PARTICIPATION_REGION", "BASE_AMOUNT")
            } else {
                listOf("LICENSE_LIMIT", "PARTICIPATION_REGION", "PURCHASE_ITEM", "BASE_AMOUNT")
            }
        jdbc.batchUpdate(
            "INSERT INTO bid_notice_user_publication_requirements(bid_notice_id, requirement_type) VALUES (?, ?)",
            requirementTypes.map { arrayOf<Any>(noticeId, it) },
        )
        return noticeId
    }

    private fun insertTarget(
        runId: Long,
        noticeId: Long,
    ): Long =
        jdbc.queryForObject(
            """
            INSERT INTO bid_notice_purchase_item_collection_targets
                (collection_run_id, bid_notice_id, business_type, selected_source_version_at, direct_request_key)
            SELECT ?, id, 'GOODS', source_version_at, ? FROM bid_notices WHERE id=? RETURNING id
            """.trimIndent(),
            Long::class.java,
            runId,
            "purchase-item:run=$runId:notice=$noticeId:business=GOODS",
            noticeId,
        )!!

    private fun attachProcessedPage(
        runId: Long,
        targetId: Long,
        rows: List<Staging>,
    ) {
        val pageNo = 1
        val requestKey = "purchase-$runId-$targetId-$pageNo"
        val jobId =
            insertJob(runId, requestKey, "PURCHASE_ITEM", "PURCHASE_ITEM", "GOODS", "BID_NOTICE_NO", rows.size, rows.size, 0, pageNo)
        val payloadId =
            jdbc.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_source_payloads
                    (processing_job_id, request_key, source, source_operation, collection_mode, request_params, payload_json,
                     fetched_at, collection_run_id, collection_operation, business_type, query_type, page_no,
                     collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', 'getBidPblancListInfoThngPurchsObjPrdct', 'MANUAL_REPAIR', '{}'::jsonb, '{}'::jsonb,
                        ?, ?, 'PURCHASE_ITEM', 'GOODS', 'BID_NOTICE_NO', ?, ?, 1, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                requestKey,
                AT,
                runId,
                pageNo,
                targetId,
                rows.size,
            )!!
        jdbc.update("INSERT INTO bid_notice_purchase_item_target_payloads(target_id, source_payload_id) VALUES (?, ?)", targetId, payloadId)
        rows.forEachIndexed { index, row ->
            jdbc.update(
                """
                INSERT INTO bid_notice_purchase_item_staging_rows
                    (target_id, source_payload_id, source_item_index, bid_clsfc_no, product_sequence_no,
                     item_classification_name, quantity, unit_price)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                targetId,
                payloadId,
                index,
                row.key,
                row.sequence,
                row.name,
                row.quantity,
                row.unitPrice,
            )
        }
        jdbc.update(
            "UPDATE bid_notice_purchase_item_collection_targets SET expected_direct_payload_count=1, outcome='SOURCE_RECEIVED', resolved_at=? WHERE id=?",
            AT,
            targetId,
        )
    }

    private fun insertJob(
        runId: Long?,
        requestKey: String,
        payloadType: String,
        operation: String?,
        businessType: String?,
        queryType: String?,
        itemCount: Int,
        succeeded: Int,
        failed: Int,
        pageNo: Int = 1,
    ): Long =
        jdbc.queryForObject(
            """
            INSERT INTO nara_source_payload_processing_jobs
                (payload_type, request_key, collection_run_id, collection_operation, business_type, query_type, page_no,
                 status, item_count, succeeded_item_count, failed_item_count, excluded_item_count, processed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?) RETURNING id
            """.trimIndent(),
            Long::class.java,
            payloadType,
            requestKey,
            runId,
            operation,
            businessType,
            queryType,
            pageNo,
            if (failed > 0) "PARTIALLY_PROCESSED" else "PROCESSED",
            itemCount,
            succeeded,
            failed,
            AT,
        )!!

    private fun complete(runId: Long) =
        runPort.completeOperation(
            NaraCollectionRunOperationCompleteSaveCommand(runId, NaraCollectionRunOperation.PURCHASE_ITEM, AT.plusMinutes(5)),
        )

    private fun activeItems(noticeId: Long): List<String> =
        jdbc.queryForList(
            """
            SELECT bid_clsfc_no || ':' || product_sequence_no || ':' || item_classification_name
            FROM bid_notice_purchase_items WHERE bid_notice_id=? AND deleted_at IS NULL
            ORDER BY bid_clsfc_no, product_sequence_no
            """.trimIndent(),
            String::class.java,
            noticeId,
        )

    private fun sectionStatus(noticeId: Long): String? =
        jdbc
            .queryForList(
                "SELECT status FROM bid_notice_purchase_item_section_states WHERE bid_notice_id=?",
                String::class.java,
                noticeId,
            ).singleOrNull()

    private fun targetApplyResult(targetId: Long): String =
        jdbc.queryForObject(
            "SELECT apply_result FROM bid_notice_purchase_item_collection_targets WHERE id=?",
            String::class.java,
            targetId,
        )!!

    private fun targetOutcome(targetId: Long): String =
        jdbc.queryForObject(
            "SELECT outcome FROM bid_notice_purchase_item_collection_targets WHERE id=?",
            String::class.java,
            targetId,
        )!!

    private fun operationStatus(runId: Long): String =
        jdbc.queryForObject(
            "SELECT status FROM nara_collection_run_operations WHERE collection_run_id=? AND operation='PURCHASE_ITEM'",
            String::class.java,
            runId,
        )!!

    private data class TargetContext(
        val runId: Long,
        val targetId: Long,
    )

    private data class BatchContext(
        val runId: Long,
        val noticeIds: List<Long>,
    )

    private data class Staging(
        val key: String,
        val sequence: Int,
        val name: String,
        val quantity: BigDecimal,
        val unitPrice: BigDecimal,
    )

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-07T10:00:00+09:00")
        val FIXED_CLOCK: Clock = Clock.fixed(AT.toInstant(), ZoneOffset.UTC)
    }
}
