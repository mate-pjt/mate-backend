package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind.BASE_AMOUNT_TARGET
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind.ENRICHMENT_STATUS
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind.PURCHASE_ITEM_TARGET
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind.SOURCE_PAYLOAD_JOB
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome.FAILED
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome.HAS_ROWS
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome.NO_ROWS
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome.UNKNOWN
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType.BASE_AMOUNT
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType.LICENSE_LIMIT
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType.PARTICIPATION_REGION
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType.PURCHASE_ITEM
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime
import java.util.Comparator
import java.util.UUID

/** 실제 PostgreSQL에서 원본 수집 행의 연결 조건과 사용자 공개 evidence mapping을 검증한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(BidNoticeUserPublicationEvidencePersistenceAdapter::class, TestcontainersConfiguration::class)
class BidNoticeUserPublicationEvidencePersistenceAdapterTest {
    @Autowired
    private lateinit var evidenceReadPort: BidNoticeUserPublicationEvidenceReadPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs, bid_notices RESTART IDENTITY CASCADE")
    }

    @Test
    fun `면허와 지역은 같은 run의 공고 snapshot과 terminal 현재 상태만 결과로 변환한다`() {
        val licenseRunId = insertRun("ENRICHMENT-LICENSE")
        val hasRowsNoticeId = insertNotice("ENRICHMENT-HAS")
        val noRowsNoticeId = insertNotice("ENRICHMENT-NO")
        val failedNoticeId = insertNotice("ENRICHMENT-FAILED")
        val unknownNoticeId = insertNotice("ENRICHMENT-UNKNOWN")
        insertTerminalOperation(licenseRunId, "LICENSE_LIMIT", "PARTIALLY_FAILED", at(12))
        listOf(hasRowsNoticeId, noRowsNoticeId, failedNoticeId, unknownNoticeId).forEach { insertRunNotice(licenseRunId, it) }
        insertEnrichment(hasRowsNoticeId, licenseRunId, "LICENSE_LIMIT", "HAS_ROWS", at(8))
        insertEnrichment(noRowsNoticeId, licenseRunId, "LICENSE_LIMIT", "NO_ROWS", at(9))
        insertEnrichment(failedNoticeId, licenseRunId, "LICENSE_LIMIT", "FETCH_FAILED", at(10))
        insertEnrichment(unknownNoticeId, licenseRunId, "LICENSE_LIMIT", "UNKNOWN", at(11))

        assertFacts(
            evidenceReadPort.findFacts(licenseRunId, NaraCollectionRunOperation.LICENSE_LIMIT),
            fact(hasRowsNoticeId, LICENSE_LIMIT, HAS_ROWS, ENRICHMENT_STATUS, licenseRunId, at(8)),
            fact(noRowsNoticeId, LICENSE_LIMIT, NO_ROWS, ENRICHMENT_STATUS, licenseRunId, at(9)),
            fact(failedNoticeId, LICENSE_LIMIT, FAILED, ENRICHMENT_STATUS, licenseRunId, at(10)),
            fact(unknownNoticeId, LICENSE_LIMIT, UNKNOWN, ENRICHMENT_STATUS, licenseRunId, at(11)),
        )

        val regionRunId = insertRun("ENRICHMENT-REGION")
        val regionNoticeId = insertNotice("ENRICHMENT-REGION-NOTICE")
        insertTerminalOperation(regionRunId, "PARTICIPATION_REGION", "COMPLETED", at(13))
        insertRunNotice(regionRunId, regionNoticeId)
        insertEnrichment(regionNoticeId, regionRunId, "PARTICIPATION_REGION", "NO_ROWS", at(12))
        assertFacts(
            evidenceReadPort.findFacts(regionRunId, NaraCollectionRunOperation.PARTICIPATION_REGION),
            fact(regionNoticeId, PARTICIPATION_REGION, NO_ROWS, ENRICHMENT_STATUS, regionRunId, at(12)),
        )
    }

    @Test
    fun `보강은 generic 실패와 stale 상태 및 삭제 run을 사실로 만들지 않는다`() {
        val genericRunId = insertRun("ENRICHMENT-GENERIC")
        val genericNoticeId = insertNotice("ENRICHMENT-GENERIC-NOTICE")
        insertTerminalOperation(genericRunId, "LICENSE_LIMIT", "FAILED", at(10))
        insertRunNotice(genericRunId, genericNoticeId)

        val regionGenericRunId = insertRun("ENRICHMENT-REGION-GENERIC")
        val regionGenericNoticeId = insertNotice("ENRICHMENT-REGION-GENERIC-NOTICE")
        insertTerminalOperation(regionGenericRunId, "PARTICIPATION_REGION", "FAILED", at(10))
        insertRunNotice(regionGenericRunId, regionGenericNoticeId)

        val staleRunId = insertRun("ENRICHMENT-STALE")
        val currentRunId = insertRun("ENRICHMENT-CURRENT")
        val staleNoticeId = insertNotice("ENRICHMENT-STALE-NOTICE")
        insertTerminalOperation(staleRunId, "LICENSE_LIMIT", "COMPLETED", at(10))
        insertRunNotice(staleRunId, staleNoticeId)
        insertEnrichment(staleNoticeId, currentRunId, "LICENSE_LIMIT", "HAS_ROWS", at(11))

        val deletedRunId = insertRun("ENRICHMENT-DELETED", deleted = true)
        val deletedNoticeId = insertNotice("ENRICHMENT-DELETED-NOTICE")
        insertTerminalOperation(deletedRunId, "LICENSE_LIMIT", "COMPLETED", at(10))
        insertRunNotice(deletedRunId, deletedNoticeId)
        insertEnrichment(deletedNoticeId, deletedRunId, "LICENSE_LIMIT", "NO_ROWS", at(9))

        assertThat(evidenceReadPort.findFacts(genericRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isEmpty()
        assertThat(evidenceReadPort.findFacts(regionGenericRunId, NaraCollectionRunOperation.PARTICIPATION_REGION)).isEmpty()
        assertThat(evidenceReadPort.findFacts(staleRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isEmpty()
        assertThat(evidenceReadPort.findFacts(deletedRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isEmpty()
    }

    @Test
    fun `구매품목은 연결된 외부 실패와 현재 section 및 terminal target jobs만 결과로 만든다`() {
        val runId = insertRun("PURCHASE-POSITIVE")
        insertTerminalOperation(runId, "PURCHASE_ITEM", "PARTIALLY_FAILED", at(18))
        val externalFailureNoticeId = insertNotice("PURCHASE-EXTERNAL", "GOODS")
        val appliedNoticeId = insertNotice("PURCHASE-APPLIED", "SERVICE")
        val retainedNoticeId = insertNotice("PURCHASE-RETAINED", "GOODS")

        insertPurchaseExternalFailure(runId, externalFailureNoticeId, "GOODS", "PURCHASE-FAIL", at(8))
        insertPurchaseSourceTarget(runId, appliedNoticeId, "SERVICE", "PURCHASE-APPLIED", "PROCESSED", "APPLIED", at(10))
        insertPurchaseSection(runId, appliedNoticeId, "NO_ROWS", at(11))
        insertPurchaseSourceTarget(runId, retainedNoticeId, "GOODS", "PURCHASE-RETAINED", "FAILED", "FAILED_RETAINED", at(12))

        assertFacts(
            evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.PURCHASE_ITEM),
            fact(externalFailureNoticeId, PURCHASE_ITEM, FAILED, PURCHASE_ITEM_TARGET, runId, at(8)),
            fact(appliedNoticeId, PURCHASE_ITEM, NO_ROWS, PURCHASE_ITEM_TARGET, runId, at(11)),
            fact(retainedNoticeId, PURCHASE_ITEM, FAILED, PURCHASE_ITEM_TARGET, runId, at(12)),
        )
    }

    @Test
    fun `기간 묶음 원문으로 끝난 구매품목도 연결된 모든 묶음 원문이 처리됐으면 결과로 만든다`() {
        val runId = insertRun("PURCHASE-WINDOW")
        insertTerminalOperation(runId, "PURCHASE_ITEM", "PARTIALLY_FAILED", at(18))
        val processedPayloadId = insertPurchaseWindowPayload(runId, "GOODS", "PURCHASE-WINDOW-1", "PROCESSED", at(9), pageNo = 1)
        val partialPayloadId = insertPurchaseWindowPayload(runId, "GOODS", "PURCHASE-WINDOW-2", "PARTIALLY_PROCESSED", at(10), pageNo = 2)
        val failedPayloadId = insertPurchaseWindowPayload(runId, "GOODS", "PURCHASE-WINDOW-3", "FAILED", at(11), pageNo = 3)
        val receivedPayloadId = insertPurchaseWindowPayload(runId, "GOODS", "PURCHASE-WINDOW-4", "RECEIVED", at(11), pageNo = 4)

        val appliedNoticeId = insertNotice("PURCHASE-WIN-OK", "GOODS")
        insertPurchaseWindowTarget(runId, appliedNoticeId, "WIN-OK", "APPLIED", at(12), processedPayloadId, partialPayloadId)
        insertPurchaseSection(runId, appliedNoticeId, "HAS_ROWS", at(12))
        val retainedNoticeId = insertNotice("PURCHASE-WIN-KEEP", "GOODS")
        insertPurchaseWindowTarget(runId, retainedNoticeId, "WIN-KEEP", "FAILED_RETAINED", at(13), failedPayloadId)
        val unfinishedNoticeId = insertNotice("PURCHASE-WIN-WAIT", "GOODS")
        insertPurchaseWindowTarget(runId, unfinishedNoticeId, "WIN-WAIT", "APPLIED", at(14), processedPayloadId, receivedPayloadId)
        insertPurchaseSection(runId, unfinishedNoticeId, "HAS_ROWS", at(14))

        assertFacts(
            evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.PURCHASE_ITEM),
            fact(appliedNoticeId, PURCHASE_ITEM, HAS_ROWS, PURCHASE_ITEM_TARGET, runId, at(12)),
            fact(retainedNoticeId, PURCHASE_ITEM, FAILED, PURCHASE_ITEM_TARGET, runId, at(13)),
        )
    }

    @Test
    fun `구매품목 pending 미조정 skipped superseded 및 terminal Job 부족은 사실이 아니다`() {
        val runId = insertRun("PURCHASE-NEGATIVE")
        insertTerminalOperation(runId, "PURCHASE_ITEM", "FAILED", at(18))
        val pendingId = insertNotice("PURCHASE-PENDING", "GOODS")
        insertPurchaseTarget(runId, pendingId, "GOODS", "PURCHASE-PENDING", expectedCount = null)

        val unreconciledId = insertNotice("PURCHASE-UNRECONCILED", "GOODS")
        insertPurchaseSourceTarget(runId, unreconciledId, "GOODS", "PURCHASE-UNRECONCILED", "PROCESSED", "APPLIED", at(10))

        val supersededId = insertNotice("PURCHASE-SUPERSEDED", "SERVICE")
        insertPurchaseSourceTarget(runId, supersededId, "SERVICE", "PURCHASE-SUPERSEDED", "PROCESSED", "SUPERSEDED", at(11))

        val skippedId = insertNotice("PURCHASE-SKIPPED", "GOODS")
        insertPurchaseSkippedTarget(runId, skippedId, "GOODS", "PURCHASE-SKIPPED", at(12))

        val incompleteId = insertNotice("PURCHASE-INCOMPLETE", "GOODS")
        insertPurchaseSourceTarget(
            runId,
            incompleteId,
            "GOODS",
            "PURCHASE-INCOMPLETE",
            "PROCESSED",
            "FAILED_RETAINED",
            at(13),
            expectedCount = 2,
        )

        val genericRunId = insertRun("PURCHASE-GENERIC")
        val genericNoticeId = insertNotice("PURCHASE-GENERIC-NOTICE", "GOODS")
        insertTerminalOperation(genericRunId, "PURCHASE_ITEM", "FAILED", at(18))
        insertRunNotice(genericRunId, genericNoticeId)

        val mismatchedFailureId = insertNotice("PURCHASE-MM-FAIL", "GOODS")
        insertPurchaseExternalFailure(runId, mismatchedFailureId, "SERVICE", "PURCHASE-MISMATCHED-FAILURE", at(14))

        val mismatchedAppliedId = insertNotice("PURCHASE-MM-APPLY", "GOODS")
        insertPurchaseSourceTarget(
            runId,
            mismatchedAppliedId,
            "SERVICE",
            "PURCHASE-MISMATCHED-APPLIED",
            "PROCESSED",
            "APPLIED",
            at(15),
        )
        insertPurchaseSection(runId, mismatchedAppliedId, "NO_ROWS", at(16))

        val mismatchedRetainedId = insertNotice("PURCHASE-MM-RETAIN", "GOODS")
        insertPurchaseSourceTarget(
            runId,
            mismatchedRetainedId,
            "SERVICE",
            "PURCHASE-MISMATCHED-RETAINED",
            "FAILED",
            "FAILED_RETAINED",
            at(17),
        )

        assertThat(evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.PURCHASE_ITEM)).isEmpty()
        assertThat(evidenceReadPort.findFacts(genericRunId, NaraCollectionRunOperation.PURCHASE_ITEM)).isEmpty()
    }

    @Test
    fun `자동 direct 기초금액은 실제 값 정상 0건 실패 부분 결과 및 외부 실패를 구분한다`() {
        val runId = insertRun("BASE-DIRECT")
        insertTerminalOperation(runId, "BASE_AMOUNT", "PARTIALLY_FAILED", at(18))
        val hasRowsId = insertNotice("BASE-HAS")
        val noRowsId = insertNotice("BASE-NO")
        val failedId = insertNotice("BASE-FAILED")
        val unknownId = insertNotice("BASE-UNKNOWN")
        val externalId = insertNotice("BASE-EXTERNAL")

        val hasRowsPayloadId = insertAutomaticBaseTarget(runId, hasRowsId, "BASE-HAS", "PROCESSED", at(8), itemCount = 1)
        insertBaseAmountValue(hasRowsId, hasRowsPayloadId)
        insertAutomaticBaseTarget(runId, noRowsId, "BASE-NO", "PROCESSED", at(9))
        insertAutomaticBaseTarget(runId, failedId, "BASE-FAILED", "FAILED", at(10))
        insertAutomaticBaseTarget(runId, unknownId, "BASE-UNKNOWN", "PARTIALLY_PROCESSED", at(11), itemCount = 2)
        insertBaseExternalFailure(runId, externalId, "BASE-EXTERNAL", at(12))

        assertFacts(
            evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(hasRowsId, BASE_AMOUNT, HAS_ROWS, BASE_AMOUNT_TARGET, runId, at(8)),
            fact(noRowsId, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, runId, at(9)),
            fact(failedId, BASE_AMOUNT, FAILED, BASE_AMOUNT_TARGET, runId, at(10)),
            fact(unknownId, BASE_AMOUNT, UNKNOWN, BASE_AMOUNT_TARGET, runId, at(11)),
            fact(externalId, BASE_AMOUNT, FAILED, BASE_AMOUNT_TARGET, runId, at(12)),
        )
    }

    @Test
    fun `수동 기초금액은 요청 payload terminal Job 또는 matching 실패 event를 요구한다`() {
        val successRunId = insertRun("BASE-MANUAL-SUCCESS")
        val successNoticeId = insertNotice("BASE-MANUAL-SUCCESS-NOTICE")
        insertTerminalOperation(successRunId, "BASE_AMOUNT", "COMPLETED", at(12))
        insertManualBaseSuccess(successRunId, successNoticeId, "SUCCEEDED", "BASE-MANUAL-SUCCESS", at(10))

        val noDataRunId = insertRun("BASE-MANUAL-NO-DATA")
        val noDataNoticeId = insertNotice("BASE-MANUAL-NO-DATA-NOTICE")
        insertTerminalOperation(noDataRunId, "BASE_AMOUNT", "COMPLETED", at(12))
        insertManualBaseSuccess(noDataRunId, noDataNoticeId, "NO_DATA", "BASE-MANUAL-NO-DATA", at(10))

        val failureRunId = insertRun("BASE-MANUAL-FAILURE")
        val failureNoticeId = insertNotice("BASE-MANUAL-FAILURE-NOTICE")
        insertTerminalOperation(failureRunId, "BASE_AMOUNT", "FAILED", at(12))
        insertManualBaseFailure(failureRunId, failureNoticeId, "BASE-MANUAL-FAILURE", at(10), withEvent = true)

        val sourceJobFailureRunId = insertRun("BASE-MANUAL-JOB-FAILURE")
        val sourceJobFailureNoticeId = insertNotice("BASE-MANUAL-JOB-FAILURE-NOTICE")
        insertTerminalOperation(sourceJobFailureRunId, "BASE_AMOUNT", "FAILED", at(12))
        insertManualBaseSourceJobFailure(sourceJobFailureRunId, sourceJobFailureNoticeId, "BASE-MANUAL-JOB-FAILURE", at(10))

        val genericRunId = insertRun("BASE-MANUAL-GENERIC")
        val genericNoticeId = insertNotice("BASE-MANUAL-GENERIC-NOTICE")
        insertTerminalOperation(genericRunId, "BASE_AMOUNT", "FAILED", at(12))
        insertManualBaseFailure(genericRunId, genericNoticeId, "BASE-MANUAL-GENERIC", at(10), withEvent = false)

        assertFacts(
            evidenceReadPort.findFacts(successRunId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(successNoticeId, BASE_AMOUNT, HAS_ROWS, BASE_AMOUNT_TARGET, successRunId, at(10)),
        )
        assertFacts(
            evidenceReadPort.findFacts(noDataRunId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(noDataNoticeId, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, noDataRunId, at(10)),
        )
        assertFacts(
            evidenceReadPort.findFacts(failureRunId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(failureNoticeId, BASE_AMOUNT, FAILED, BASE_AMOUNT_TARGET, failureRunId, at(10)),
        )
        assertFacts(
            evidenceReadPort.findFacts(sourceJobFailureRunId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(sourceJobFailureNoticeId, BASE_AMOUNT, FAILED, BASE_AMOUNT_TARGET, sourceJobFailureRunId, at(10)),
        )
        assertThat(evidenceReadPort.findFacts(genericRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEmpty()
    }

    @Test
    fun `WINDOW 기초금액은 공고 snapshot terminal operation과 실제 terminal source jobs로 결과를 구분한다`() {
        val hasRowsRunId = insertWindowRun("WINDOW-HAS", "COMPLETED", "PROCESSED", withValue = true)
        val noRowsRunId = insertWindowRun("WINDOW-NO", "COMPLETED", "PROCESSED")
        val failedRunId = insertWindowRun("WINDOW-FAILED", "FAILED", "FAILED")
        val unknownRunId = insertWindowPartialRun("WINDOW-UNKNOWN")

        assertFacts(
            evidenceReadPort.findFacts(hasRowsRunId.runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(hasRowsRunId.noticeId, BASE_AMOUNT, HAS_ROWS, SOURCE_PAYLOAD_JOB, hasRowsRunId.runId, at(12)),
        )
        assertFacts(
            evidenceReadPort.findFacts(noRowsRunId.runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(noRowsRunId.noticeId, BASE_AMOUNT, NO_ROWS, SOURCE_PAYLOAD_JOB, noRowsRunId.runId, at(12)),
        )
        assertFacts(
            evidenceReadPort.findFacts(failedRunId.runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(failedRunId.noticeId, BASE_AMOUNT, FAILED, SOURCE_PAYLOAD_JOB, failedRunId.runId, at(12)),
        )
        assertFacts(
            evidenceReadPort.findFacts(unknownRunId.runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(unknownRunId.noticeId, BASE_AMOUNT, UNKNOWN, SOURCE_PAYLOAD_JOB, unknownRunId.runId, at(12)),
        )
    }

    @Test
    fun `공고 snapshot이 없는 기초금액 전용 실행은 묶음 원문이 값을 저장한 공고만 결과로 만든다`() {
        val runId = insertRun("WINDOW-ONLY")
        insertTerminalOperation(runId, "BASE_AMOUNT", "COMPLETED", at(12))
        val payloadId = insertWindowPayload(runId, null, "CONSTRUCTION", "WINDOW-ONLY", "PROCESSED", at(10), 1)
        val savedNoticeId = insertNotice("WINDOW-ONLY-SAVED")
        insertBaseAmountValue(savedNoticeId, payloadId)
        insertNotice("WINDOW-ONLY-NO-VALUE")
        val deletedNoticeId = insertNotice("WINDOW-ONLY-DELETED")
        insertBaseAmountValue(deletedNoticeId, payloadId)
        jdbcTemplate.update("UPDATE bid_notices SET deleted_at = ? WHERE id = ?", at(11), deletedNoticeId)

        assertFacts(
            evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(savedNoticeId, BASE_AMOUNT, HAS_ROWS, SOURCE_PAYLOAD_JOB, runId, at(12)),
        )
    }

    @Test
    fun `기초금액 전용 실행에서 값을 저장한 원문의 처리 기록이 삭제됐으면 그 공고를 결과로 만들지 않는다`() {
        val runId = insertRun("WINDOW-ONLY-JOB")
        insertTerminalOperation(runId, "BASE_AMOUNT", "COMPLETED", at(12))
        val validPayloadId = insertWindowPayload(runId, null, "CONSTRUCTION", "WINDOW-ONLY-JOB-VALID", "PROCESSED", at(10), 1)
        val validNoticeId = insertNotice("WINDOW-ONLY-JOB-VALID")
        insertBaseAmountValue(validNoticeId, validPayloadId)
        val deletedJobPayloadId = insertWindowPayload(runId, null, "CONSTRUCTION", "WINDOW-ONLY-JOB-DELETED", "PROCESSED", at(10), 2)
        insertBaseAmountValue(insertNotice("WINDOW-ONLY-JOB-DELETED"), deletedJobPayloadId)
        jdbcTemplate.update(
            """
            UPDATE nara_source_payload_processing_jobs SET deleted_at = ?
            WHERE id = (SELECT processing_job_id FROM bid_notice_base_amount_source_payloads WHERE id = ?)
            """.trimIndent(),
            at(11),
            deletedJobPayloadId,
        )

        assertFacts(
            evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(validNoticeId, BASE_AMOUNT, HAS_ROWS, SOURCE_PAYLOAD_JOB, runId, at(12)),
        )
    }

    @Test
    fun `기초금액 generic no-source unchecked pending skipped aborted는 사실이 아니다`() {
        val genericRunId = insertRun("BASE-GENERIC")
        val genericNoticeId = insertNotice("BASE-GENERIC-NOTICE")
        insertTerminalOperation(genericRunId, "BASE_AMOUNT", "FAILED", at(12))
        insertRunNotice(genericRunId, genericNoticeId)
        jdbcTemplate.update("INSERT INTO bid_notice_base_amount_collection_states(bid_notice_id) VALUES (?)", genericNoticeId)

        val pendingRunId = insertRun("BASE-PENDING")
        val pendingNoticeId = insertNotice("BASE-PENDING-NOTICE")
        insertTerminalOperation(pendingRunId, "BASE_AMOUNT", "COMPLETED", at(12))
        insertRunNotice(pendingRunId, pendingNoticeId)
        insertWindowPayload(pendingRunId, null, "CONSTRUCTION", "BASE-PENDING", "RECEIVED", at(10), 1)

        val skippedRunId = insertRun("BASE-SKIPPED")
        insertTerminalOperation(skippedRunId, "BASE_AMOUNT", "SKIPPED", at(12))
        val abortedRunId = insertRun("BASE-ABORTED")
        insertTerminalOperation(abortedRunId, "BASE_AMOUNT", "ABORTED", at(12))

        assertThat(evidenceReadPort.findFacts(genericRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEmpty()
        assertThat(evidenceReadPort.findFacts(pendingRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEmpty()
        assertThat(evidenceReadPort.findFacts(skippedRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEmpty()
        assertThat(evidenceReadPort.findFacts(abortedRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEmpty()
    }

    @Test
    fun `삭제된 enrichment status와 source payload Job은 terminal 사실이 아니다`() {
        val enrichmentRunId = insertRun("DELETED-ENRICHMENT-EVIDENCE")
        val enrichmentNoticeId = insertNotice("DELETED-ENRICHMENT")
        insertTerminalOperation(enrichmentRunId, "LICENSE_LIMIT", "COMPLETED", at(12))
        insertRunNotice(enrichmentRunId, enrichmentNoticeId)
        insertEnrichment(enrichmentNoticeId, enrichmentRunId, "LICENSE_LIMIT", "HAS_ROWS", at(10))
        jdbcTemplate.update(
            "UPDATE bid_notice_enrichment_statuses SET deleted_at = ? WHERE bid_notice_id = ? AND collection_run_id = ?",
            at(13),
            enrichmentNoticeId,
            enrichmentRunId,
        )

        val purchaseRunId = insertRun("DELETED-PURCHASE-PAYLOAD")
        val purchaseNoticeId = insertNotice("DELETED-PURCHASE", "GOODS")
        insertTerminalOperation(purchaseRunId, "PURCHASE_ITEM", "COMPLETED", at(12))
        val purchaseTargetId =
            insertPurchaseSourceTarget(
                purchaseRunId,
                purchaseNoticeId,
                "GOODS",
                "DELETED-PURCHASE",
                "PROCESSED",
                "APPLIED",
                at(10),
            )
        insertPurchaseSection(purchaseRunId, purchaseNoticeId, "NO_ROWS", at(11))
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_source_payloads
            SET deleted_at = ?
            WHERE id = (
                SELECT source_payload_id
                FROM bid_notice_purchase_item_target_payloads
                WHERE target_id = ?
            )
            """.trimIndent(),
            at(13),
            purchaseTargetId,
        )

        val baseRunId = insertRun("DELETED-BASE-JOB")
        val baseNoticeId = insertNotice("DELETED-BASE-JOB")
        insertTerminalOperation(baseRunId, "BASE_AMOUNT", "COMPLETED", at(12))
        insertAutomaticBaseTarget(baseRunId, baseNoticeId, "DELETED-BASE-JOB", "PROCESSED", at(10))
        jdbcTemplate.update(
            "UPDATE nara_source_payload_processing_jobs SET deleted_at = ? WHERE collection_run_id = ?",
            at(13),
            baseRunId,
        )

        assertThat(evidenceReadPort.findFacts(enrichmentRunId, NaraCollectionRunOperation.LICENSE_LIMIT)).isEmpty()
        assertThat(evidenceReadPort.findFacts(purchaseRunId, NaraCollectionRunOperation.PURCHASE_ITEM)).isEmpty()
        assertThat(evidenceReadPort.findFacts(baseRunId, NaraCollectionRunOperation.BASE_AMOUNT)).isEmpty()
    }

    @Test
    fun `공개와 무관한 operation은 조회하지 않고 같은 요구사항에서는 가장 이른 근거를 고른다`() {
        val runId = insertRun("EARLIEST")
        val noticeId = insertNotice("EARLIEST-NOTICE")
        insertTerminalOperation(runId, "BASE_AMOUNT", "COMPLETED", at(12))
        insertRunNotice(runId, noticeId)
        insertWindowPayload(runId, noticeId, "CONSTRUCTION", "EARLIEST-WINDOW", "PROCESSED", at(9), 1, window = true)
        insertAutomaticBaseTarget(runId, noticeId, "EARLIEST-DIRECT", "PROCESSED", at(8))

        assertFacts(
            evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(noticeId, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, runId, at(8)),
        )

        val tieRunId = insertRun("DETERMINISTIC-TIE")
        val tieNoticeId = insertNotice("DETERMINISTIC-TIE-NOTICE")
        insertTerminalOperation(tieRunId, "BASE_AMOUNT", "COMPLETED", at(12))
        insertRunNotice(tieRunId, tieNoticeId)
        insertWindowPayload(tieRunId, tieNoticeId, "CONSTRUCTION", "TIE-WINDOW", "PROCESSED", at(11), 1, window = true)
        insertAutomaticBaseTarget(tieRunId, tieNoticeId, "TIE-DIRECT", "PROCESSED", at(12))
        assertFacts(
            evidenceReadPort.findFacts(tieRunId, NaraCollectionRunOperation.BASE_AMOUNT),
            fact(tieNoticeId, BASE_AMOUNT, NO_ROWS, BASE_AMOUNT_TARGET, tieRunId, at(12)),
        )

        assertThat(evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.BID_NOTICE_LIST)).isEmpty()
        assertThat(evidenceReadPort.findFacts(runId, NaraCollectionRunOperation.BID_RESULT)).isEmpty()
    }

    private fun insertNotice(
        key: String,
        bidType: String = "CONSTRUCTION",
    ): Long =
        required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notices(bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES (?, '00', 'publication evidence test', ?, 'NORMAL')
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                key.take(20),
                bidType,
            ),
        )

    private fun insertRun(
        key: String,
        deleted: Boolean = false,
    ): Long =
        required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs(
                    collection_run_key, collection_mode, window_start, window_end, status, started_at, deleted_at
                ) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "$key-${UUID.randomUUID()}",
                at(1),
                at(20),
                at(1),
                at(20).takeIf { deleted },
            ),
        )

    private fun insertTerminalOperation(
        runId: Long,
        operation: String,
        status: String,
        completedAt: OffsetDateTime,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations(
                collection_run_id, operation, status, total_count, fetched_count, source_payload_count,
                started_at, completed_at, error_code, error_message
            ) VALUES (?, ?, ?, 0, 0, 0, ?, ?, ?, ?)
            """.trimIndent(),
            runId,
            operation,
            status,
            at(1),
            completedAt,
            "TEST_FAILURE".takeIf { status == "FAILED" },
            "operation failed".takeIf { status == "FAILED" },
        )
    }

    private fun insertRunNotice(
        runId: Long,
        noticeId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_notices(collection_run_id, bid_notice_id, bid_ntce_no, bid_ntce_ord)
            SELECT ?, id, bid_ntce_no, bid_ntce_ord FROM bid_notices WHERE id = ?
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
        processedAt: OffsetDateTime,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_enrichment_statuses(
                bid_notice_id, enrichment_type, status, collection_run_id, processed_at
            ) VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            type,
            status,
            runId,
            processedAt,
        )
    }

    private fun insertPurchaseTarget(
        runId: Long,
        noticeId: Long,
        businessType: String,
        key: String,
        expectedCount: Int?,
    ): Long =
        required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_collection_targets(
                    collection_run_id, bid_notice_id, business_type, direct_request_key, expected_direct_payload_count
                ) VALUES (?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                runId,
                noticeId,
                businessType,
                key,
                expectedCount,
            ),
        )

    private fun insertPurchaseExternalFailure(
        runId: Long,
        noticeId: Long,
        businessType: String,
        key: String,
        failedAt: OffsetDateTime,
    ) {
        val targetId = insertPurchaseTarget(runId, noticeId, businessType, key, null)
        val failureId =
            required(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_purchase_item_collection_failure_events(
                        target_id, direct_request_key, error_code, error_message, failed_at
                    ) VALUES (?, ?, 'NARA_FAILURE', 'external failed', ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    targetId,
                    key,
                    failedAt,
                ),
            )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'EXTERNAL_FAILED', external_failure_event_id = ?, resolved_at = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            failureId,
            failedAt,
            failedAt,
            targetId,
        )
    }

    private fun insertPurchaseSourceTarget(
        runId: Long,
        noticeId: Long,
        businessType: String,
        key: String,
        jobStatus: String,
        applyResult: String,
        attemptedAt: OffsetDateTime,
        expectedCount: Int = 1,
    ): Long {
        val targetId = insertPurchaseTarget(runId, noticeId, businessType, key, expectedCount)
        val counts = if (jobStatus == "FAILED") Triple(0, 0, 0) else Triple(0, 0, 0)
        val jobId =
            insertJob(
                runId,
                "PURCHASE_ITEM",
                businessType,
                key,
                jobStatus,
                attemptedAt,
                counts,
                queryType = "BID_NOTICE_NO",
                pageNo = 1,
            )
        val payloadId =
            required(
                jdbcTemplate.queryForObject(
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
                    businessType,
                    targetId,
                ),
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_purchase_item_target_payloads(target_id, source_payload_id) VALUES (?, ?)",
            targetId,
            payloadId,
        )
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'SOURCE_RECEIVED', resolved_at = ?, apply_result = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            attemptedAt.minusMinutes(1),
            applyResult,
            attemptedAt,
            targetId,
        )
        return targetId
    }

    private fun insertPurchaseWindowPayload(
        runId: Long,
        businessType: String,
        key: String,
        jobStatus: String,
        processedAt: OffsetDateTime,
        pageNo: Int,
    ): Long {
        val jobId =
            insertJob(
                runId,
                "PURCHASE_ITEM",
                businessType,
                key,
                jobStatus,
                processedAt,
                if (jobStatus == "PARTIALLY_PROCESSED") Triple(1, 1, 0) else Triple(0, 0, 0),
                queryType = "REGISTERED_AT",
                pageNo = pageNo,
            )
        return required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_purchase_item_source_payloads(
                    processing_job_id, request_key, source, source_operation, collection_mode,
                    request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                    business_type, query_type, page_no, item_count
                ) VALUES (?, ?, 'NARA', 'GET_PRCHS_PROD_INFO', 'INCREMENTAL', '{}'::jsonb, '{}'::jsonb,
                          ?, ?, 'PURCHASE_ITEM', ?, 'REGISTERED_AT', ?, 0)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                "$key-PAYLOAD",
                processedAt.minusMinutes(1),
                runId,
                businessType,
                pageNo,
            ),
        )
    }

    private fun insertPurchaseWindowTarget(
        runId: Long,
        noticeId: Long,
        key: String,
        applyResult: String,
        attemptedAt: OffsetDateTime,
        vararg payloadIds: Long,
    ) {
        val targetId = insertPurchaseTarget(runId, noticeId, "GOODS", key, expectedCount = null)
        payloadIds.forEach { payloadId ->
            jdbcTemplate.update(
                "INSERT INTO bid_notice_purchase_item_target_payloads(target_id, source_payload_id) VALUES (?, ?)",
                targetId,
                payloadId,
            )
        }
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'SOURCE_RECEIVED', resolved_at = ?, apply_result = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            attemptedAt.minusMinutes(1),
            applyResult,
            attemptedAt,
            targetId,
        )
    }

    private fun insertPurchaseSection(
        runId: Long,
        noticeId: Long,
        status: String,
        attemptedAt: OffsetDateTime,
    ) {
        val targetId =
            required(
                jdbcTemplate.queryForObject(
                    "SELECT id FROM bid_notice_purchase_item_collection_targets WHERE collection_run_id = ? AND bid_notice_id = ?",
                    Long::class.java,
                    runId,
                    noticeId,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_purchase_item_section_states(
                bid_notice_id, status, applied_target_id, last_successful_collected_at, last_attempted_at, collection_run_id
            ) VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            status,
            targetId,
            attemptedAt.takeIf { status != "FETCH_FAILED" },
            attemptedAt,
            runId,
        )
    }

    private fun insertPurchaseSkippedTarget(
        runId: Long,
        noticeId: Long,
        businessType: String,
        key: String,
        attemptedAt: OffsetDateTime,
    ) {
        val targetId = insertPurchaseTarget(runId, noticeId, businessType, key, null)
        jdbcTemplate.update(
            """
            UPDATE bid_notice_purchase_item_collection_targets
            SET outcome = 'NOTICE_DELETED', resolved_at = ?, apply_result = 'SKIPPED', updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            attemptedAt,
            attemptedAt,
            targetId,
        )
    }

    private fun insertAutomaticBaseTarget(
        runId: Long,
        noticeId: Long,
        key: String,
        jobStatus: String,
        attemptedAt: OffsetDateTime,
        itemCount: Int = 0,
    ): Long {
        val counts =
            when (jobStatus) {
                "PARTIALLY_PROCESSED" -> Triple(1, 1, 0)
                "PROCESSED" -> Triple(itemCount, 0, 0)
                else -> Triple(0, 0, 0)
            }
        val jobId = insertJob(runId, "BASE_AMOUNT", "CONSTRUCTION", key, jobStatus, attemptedAt, counts)
        val payloadId = insertBasePayload(jobId, runId, noticeId, "CONSTRUCTION", key, attemptedAt.minusMinutes(1))
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets(
                collection_run_id, bid_notice_id, target_type, business_type,
                selected_next_check_at, request_key, source_payload_id
            ) VALUES (?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', ?, ?, ?)
            """.trimIndent(),
            runId,
            noticeId,
            at(1),
            "$key-TARGET",
            payloadId,
        )
        return payloadId
    }

    private fun insertBaseExternalFailure(
        runId: Long,
        noticeId: Long,
        key: String,
        failedAt: OffsetDateTime,
    ) {
        val requestKey = "$key-TARGET"
        val failureId = insertBaseFailureEvent(runId, noticeId, requestKey, failedAt)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_run_targets(
                collection_run_id, bid_notice_id, target_type, business_type,
                selected_next_check_at, request_key, external_failure_event_id
            ) VALUES (?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', ?, ?, ?)
            """.trimIndent(),
            runId,
            noticeId,
            at(1),
            requestKey,
            failureId,
        )
    }

    private fun insertManualBaseSuccess(
        runId: Long,
        noticeId: Long,
        status: String,
        key: String,
        completedAt: OffsetDateTime,
    ) {
        val jobId = insertJob(runId, "BASE_AMOUNT", "CONSTRUCTION", key, "PROCESSED", completedAt, Triple(0, 0, 0))
        val requestId = insertManualRequest(runId, noticeId, status, key, completedAt, jobId)
        insertBasePayload(jobId, runId, noticeId, "CONSTRUCTION", key, completedAt.minusMinutes(1), requestId)
    }

    private fun insertManualBaseFailure(
        runId: Long,
        noticeId: Long,
        key: String,
        completedAt: OffsetDateTime,
        withEvent: Boolean,
    ) {
        insertManualRequest(runId, noticeId, "FAILED", key, completedAt, null)
        if (withEvent) insertBaseFailureEvent(runId, noticeId, "$key-REQUEST", completedAt)
    }

    private fun insertManualBaseSourceJobFailure(
        runId: Long,
        noticeId: Long,
        key: String,
        failedAt: OffsetDateTime,
    ) {
        val jobId = insertJob(runId, "BASE_AMOUNT", "CONSTRUCTION", key, "PROCESSING", failedAt, Triple(0, 0, 0))
        insertManualRequest(runId, noticeId, "FAILED", key, failedAt, jobId)
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amount_collection_failure_events(
                request_key, collection_run_id, bid_notice_id, target_type, failure_source,
                processing_job_id, error_code, error_message, failed_at
            ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'SOURCE_PAYLOAD_JOB', ?, 'JOB_FAILURE', 'source job failed', ?)
            """.trimIndent(),
            "$key-REQUEST",
            runId,
            noticeId,
            jobId,
            failedAt,
        )
    }

    private fun insertManualRequest(
        runId: Long,
        noticeId: Long,
        status: String,
        key: String,
        completedAt: OffsetDateTime,
        jobId: Long?,
    ): Long =
        required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_manual_collection_requests(
                    manual_execution_id, idempotency_key, bid_notice_id, target_type, business_type,
                    status, collection_run_id, request_key, processing_job_id, processing_token,
                    processing_started_at, requested_by_principal, completed_at, last_error_code, last_error_message
                ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'CONSTRUCTION', ?, ?, ?, ?, ?, ?, 'publication-test', ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                UUID.randomUUID(),
                "$key-IDEMPOTENCY",
                noticeId,
                status,
                runId,
                "$key-REQUEST",
                jobId,
                UUID.randomUUID(),
                at(2),
                completedAt,
                "MANUAL_FAILURE".takeIf { status == "FAILED" },
                "manual failed".takeIf { status == "FAILED" },
            ),
        )

    private fun insertBaseFailureEvent(
        runId: Long,
        noticeId: Long,
        requestKey: String,
        failedAt: OffsetDateTime,
    ): Long =
        required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_collection_failure_events(
                    request_key, collection_run_id, bid_notice_id, target_type, failure_source,
                    error_code, error_message, failed_at
                ) VALUES (?, ?, ?, 'BASE_AMOUNT', 'NARA_CALL', 'NARA_FAILURE', 'external failed', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                requestKey,
                runId,
                noticeId,
                failedAt,
            ),
        )

    private fun insertWindowRun(
        key: String,
        operationStatus: String,
        jobStatus: String,
        withValue: Boolean = false,
    ): WindowFixture {
        val runId = insertRun(key)
        val noticeId = insertNotice("$key-NOTICE")
        insertTerminalOperation(runId, "BASE_AMOUNT", operationStatus, at(12))
        insertRunNotice(runId, noticeId)
        val payloadId = insertWindowPayload(runId, noticeId, "CONSTRUCTION", key, jobStatus, at(10), 1)
        if (withValue) insertBaseAmountValue(noticeId, payloadId)
        return WindowFixture(runId, noticeId)
    }

    private fun insertWindowPartialRun(key: String): WindowFixture {
        val runId = insertRun(key)
        val noticeId = insertNotice("$key-NOTICE")
        insertTerminalOperation(runId, "BASE_AMOUNT", "PARTIALLY_FAILED", at(12))
        insertRunNotice(runId, noticeId)
        insertWindowPayload(runId, noticeId, "CONSTRUCTION", "$key-PROCESSED", "PROCESSED", at(9), 1)
        insertWindowPayload(runId, noticeId, "CONSTRUCTION", "$key-FAILED", "FAILED", at(10), 2)
        return WindowFixture(runId, noticeId)
    }

    private fun insertWindowPayload(
        runId: Long,
        noticeId: Long?,
        businessType: String,
        key: String,
        jobStatus: String,
        processedAt: OffsetDateTime,
        pageNo: Int,
        window: Boolean = true,
    ): Long {
        val jobId =
            insertJob(
                runId,
                "BASE_AMOUNT",
                businessType,
                key,
                jobStatus,
                processedAt,
                Triple(0, 0, 0),
                pageNo = pageNo,
            )
        return insertBasePayload(
            jobId,
            runId,
            noticeId.takeUnless { window },
            businessType,
            key,
            processedAt.minusMinutes(1),
            requestScope = if (window) "WINDOW" else "BID_NOTICE",
        )
    }

    private fun insertJob(
        runId: Long,
        payloadType: String,
        businessType: String,
        key: String,
        status: String,
        processedAt: OffsetDateTime,
        counts: Triple<Int, Int, Int>,
        queryType: String? = null,
        pageNo: Int? = null,
    ): Long {
        val itemCount = counts.first + counts.second + counts.third
        return required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_source_payload_processing_jobs(
                    payload_type, request_key, collection_run_id, collection_operation, business_type,
                    query_type, page_no, status, processing_token, processing_started_at, processing_attempt_count,
                    item_count, succeeded_item_count, failed_item_count, excluded_item_count, processed_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                payloadType,
                "$key-JOB",
                runId,
                payloadType,
                businessType,
                queryType,
                pageNo,
                status,
                UUID.randomUUID().takeIf { status == "PROCESSING" },
                processedAt.minusMinutes(1).takeIf { status == "PROCESSING" },
                itemCount,
                counts.first,
                counts.second,
                counts.third,
                processedAt.takeIf { status in setOf("PROCESSED", "PARTIALLY_PROCESSED", "FAILED") },
            ),
        )
    }

    private fun insertBasePayload(
        jobId: Long,
        runId: Long,
        noticeId: Long?,
        businessType: String,
        key: String,
        fetchedAt: OffsetDateTime,
        manualRequestId: Long? = null,
        requestScope: String = "BID_NOTICE",
    ): Long {
        if (requestScope == "WINDOW") {
            return required(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO bid_notice_base_amount_source_payloads(
                        processing_job_id, collection_run_id, collection_operation, source_operation,
                        business_type, request_scope, request_key, request_params, item_count, payload_json, fetched_at
                    ) VALUES (?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', ?, 'WINDOW', ?, '{}'::jsonb, 0, '{}'::jsonb, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    jobId,
                    runId,
                    businessType,
                    "$key-PAYLOAD",
                    fetchedAt,
                ),
            )
        }
        return required(
            jdbcTemplate.queryForObject(
                """
                INSERT INTO bid_notice_base_amount_source_payloads(
                    processing_job_id, collection_run_id, collection_operation, source_operation,
                    business_type, request_scope, request_key, request_params, target_bid_notice_id,
                    requested_bid_ntce_no, requested_bid_ntce_ord, item_count, payload_json, fetched_at,
                    manual_collection_request_id
                )
                SELECT ?, ?, 'BASE_AMOUNT', 'BASE_AMOUNT', ?, 'BID_NOTICE', ?, '{}'::jsonb,
                       notice.id, notice.bid_ntce_no, notice.bid_ntce_ord, 0, '{}'::jsonb, ?, ?
                FROM bid_notices notice WHERE notice.id = ?
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                jobId,
                runId,
                businessType,
                "$key-PAYLOAD",
                fetchedAt,
                manualRequestId,
                noticeId,
            ),
        )
    }

    private fun insertBaseAmountValue(
        noticeId: Long,
        payloadId: Long,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_base_amounts(
                bid_notice_id, scope, base_amount, source_input_at, source_payload_id
            ) VALUES (?, 'NOTICE', 1000, ?, ?)
            """.trimIndent(),
            noticeId,
            at(8),
            payloadId,
        )
    }

    /**
     * PostgreSQL `TIMESTAMPTZ`가 보존하는 동일한 시점을 기준으로 공개 근거를 비교한다.
     *
     * 입력 오프셋은 데이터베이스에서 보존되지 않으므로 시각은 `Instant`로 비교하고,
     * 나머지 값과 목록 순서는 조회 계약 그대로 비교한다.
     *
     * @param actual 저장소에서 조회한 공개 근거 목록
     * @param expected 기대하는 공개 근거 목록
     */
    private fun assertFacts(
        actual: List<BidNoticeUserPublicationFact>,
        vararg expected: BidNoticeUserPublicationFact,
    ) {
        assertThat(actual)
            .usingRecursiveComparison()
            .withComparatorForType(
                Comparator<OffsetDateTime> { left, right -> left.toInstant().compareTo(right.toInstant()) },
                OffsetDateTime::class.java,
            ).isEqualTo(expected.toList())
    }

    private fun fact(
        noticeId: Long,
        requirementType: kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationRequirementType,
        outcome: kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationOutcome,
        evidenceKind: kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceKind,
        runId: Long,
        attemptedAt: OffsetDateTime,
    ) = BidNoticeUserPublicationFact(noticeId, requirementType, outcome, evidenceKind, runId, attemptedAt)

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private fun at(hour: Int): OffsetDateTime = OffsetDateTime.parse("2026-09-03T${hour.toString().padStart(2, '0')}:00:00+09:00")

    private data class WindowFixture(
        val runId: Long,
        val noticeId: Long,
    )
}
