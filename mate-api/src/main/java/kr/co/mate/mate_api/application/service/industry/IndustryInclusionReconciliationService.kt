package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryInclusionReconciliationResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitFinalIndustryAssemblyPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionBackfillPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitReconciliationStorePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitInclusionBackfillCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationCandidate
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationSelectionPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 후보 조회부터 최신성 재검사와 파생 데이터 확정까지 하나의 bounded transaction으로 조율한다. */
@Service
class IndustryInclusionReconciliationService(
    private val selectionPort: IndustryInclusionReconciliationSelectionPort,
    private val inclusionBackfillPort: BidNoticeLicenseLimitInclusionBackfillPort,
    private val finalIndustryAssemblyPort: BidNoticeLicenseLimitFinalIndustryAssemblyPort,
    private val reconciliationPlanner: IndustryInclusionReconciliationPlanner,
    private val reconciliationStorePort: BidNoticeLicenseLimitReconciliationStorePort,
    private val industryIndexPort: BidNoticeLicenseLimitIndustryIndexPort,
    private val clock: Clock,
) : IndustryInclusionReconciliationUseCase {
    @Transactional
    override fun reconcile(command: IndustryInclusionReconciliationCommand): IndustryInclusionReconciliationResult {
        validate(command)

        val fetchedCandidates = selectionPort.findCandidates(command.afterRequirementId, command.limit + 1)
        val pageCandidates = fetchedCandidates.take(command.limit)
        val nextRequirementId = pageCandidates.lastOrNull()?.requirementId ?: command.afterRequirementId
        if (pageCandidates.isEmpty()) {
            return IndustryInclusionReconciliationResult(0, 0, nextRequirementId, false)
        }

        selectionPort.lockBidNotices(pageCandidates.map { it.bidNoticeId })
        // 정상 동시 게시 교체는 최초 후보와 잠금 후 조회의 identity 차이로 제외한다.
        val latestByRequirementId =
            selectionPort
                .findCurrentCandidates(pageCandidates.map { it.requirementId })
                .associateBy { it.requirementId }
        val currentPageCandidates =
            pageCandidates.filter { candidate -> latestByRequirementId[candidate.requirementId] == candidate }
        val sources = findCurrentSources(currentPageCandidates)
        val acceptedNoticeIds = sources.map(IndustryInclusionReconciliationSource::bidNoticeId).toSet()
        val acceptedPageCandidates = currentPageCandidates.filter { it.bidNoticeId in acceptedNoticeIds }
        if (sources.isEmpty()) {
            return IndustryInclusionReconciliationResult(0, 0, nextRequirementId, fetchedCandidates.size > command.limit)
        }
        val synchronizedAt = OffsetDateTime.now(clock)
        // cursor 밖의 페이지도 포함한 전체 요구조건을 보강한 뒤 동일 선택 집합으로 표시 업종을 합친다.
        val snapshotResult =
            inclusionBackfillPort.synchronize(
                BidNoticeLicenseLimitInclusionBackfillCommand(
                    requirementIds = sources.flatMap(IndustryInclusionReconciliationSource::requirementIds),
                    synchronizedAt = synchronizedAt,
                ),
            )
        val industriesByNoticeId =
            finalIndustryAssemblyPort.readSources(sources.associate { it.bidNoticeId to it.selectedSourcePayloadIds })
        val plan = reconciliationPlanner.plan(sources, industriesByNoticeId)
        reconciliationStorePort.store(plan, synchronizedAt)
        industryIndexPort.synchronize(
            BidNoticeLicenseLimitIndustryIndexSyncCommand(
                bidNoticeIds = acceptedNoticeIds,
                synchronizedAt = synchronizedAt,
            ),
        )

        return IndustryInclusionReconciliationResult(
            processedRequirementCount = acceptedPageCandidates.size,
            updatedSnapshotCount = snapshotResult.updatedSnapshotCount,
            nextRequirementId = nextRequirementId,
            hasMore = fetchedCandidates.size > command.limit,
        )
    }

    /** 같은 게시의 모든 선택 원문이 요구조건으로 남아 있는지 확인하고 전체 재계산 입력을 만든다. */
    private fun findCurrentSources(
        currentPageCandidates: List<IndustryInclusionReconciliationCandidate>,
    ): List<IndustryInclusionReconciliationSource> {
        if (currentPageCandidates.isEmpty()) return emptyList()
        val expectedByNoticeId = currentPageCandidates.groupBy { it.bidNoticeId }
        val currentByNoticeId =
            selectionPort
                .findCurrentSourceRequirements(expectedByNoticeId.keys)
                .groupBy { it.bidNoticeId }

        return expectedByNoticeId.keys.sorted().mapNotNull { bidNoticeId ->
            val expectedRows = expectedByNoticeId.getValue(bidNoticeId)
            val expected = expectedRows.first()
            require(expectedRows.all { it.hasSamePublication(expected) }) {
                "같은 공고의 page 요구조건이 서로 다른 게시 identity를 가리킵니다. bidNoticeId=$bidNoticeId"
            }
            val currentRows = currentByNoticeId[bidNoticeId].orEmpty()
            require(currentRows.isNotEmpty() && currentRows.all { it.hasSamePublication(expected) }) {
                "current publication source의 요구조건 계층이 게시 identity와 일치하지 않습니다. bidNoticeId=$bidNoticeId"
            }
            require(currentRows.map { it.sourcePayloadId }.toSet() == expected.selectedSourcePayloadIds) {
                "게시 선택 원문 전체의 요구조건 계층이 필요합니다. bidNoticeId=$bidNoticeId"
            }
            IndustryInclusionReconciliationSource(
                bidNoticeId = bidNoticeId,
                sourcePayloadId = expected.publicationSourcePayloadId,
                collectionRunId = expected.collectionRunId,
                finalIndustryFingerprint = expected.finalIndustryFingerprint,
                requirementIds = currentRows.map { it.requirementId }.distinct().sorted(),
                selectedSourceCount = expected.selectedSourceCount,
                selectedSourcePayloadIds = expected.selectedSourcePayloadIds,
            )
        }
    }

    /** 서로 다른 페이지의 요구조건이어도 대표·실행·fingerprint·전체 선택 집합이 같으면 같은 게시다. */
    private fun IndustryInclusionReconciliationCandidate.hasSamePublication(other: IndustryInclusionReconciliationCandidate): Boolean =
        bidNoticeId == other.bidNoticeId &&
            publicationSourcePayloadId == other.publicationSourcePayloadId &&
            selectedSourceCount == other.selectedSourceCount &&
            selectedSourcePayloadIds == other.selectedSourcePayloadIds &&
            collectionRunId == other.collectionRunId &&
            finalIndustryFingerprint == other.finalIndustryFingerprint

    private fun validate(command: IndustryInclusionReconciliationCommand) {
        if (command.afterRequirementId != null && command.afterRequirementId <= 0) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "afterRequirementId는 양수여야 합니다.")
        }
        if (command.limit !in MIN_LIMIT..MAX_LIMIT) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "limit은 1 이상 500 이하여야 합니다.")
        }
    }

    private companion object {
        private const val MIN_LIMIT = 1
        private const val MAX_LIMIT = 500
    }
}
