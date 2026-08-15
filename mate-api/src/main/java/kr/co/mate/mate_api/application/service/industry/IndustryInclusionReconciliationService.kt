package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.IndustryInclusionReconciliationUseCase
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryInclusionReconciliationResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionBackfillPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitInclusionBackfillCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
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
        val latestByRequirementId =
            selectionPort
                .findLatestCandidates(pageCandidates.map { it.requirementId })
                .associateBy { it.requirementId }
        val currentCandidates =
            pageCandidates.filter { candidate -> latestByRequirementId[candidate.requirementId] == candidate }
        val synchronizedAt = OffsetDateTime.now(clock)
        val snapshotResult =
            inclusionBackfillPort.synchronize(
                BidNoticeLicenseLimitInclusionBackfillCommand(
                    requirementIds = currentCandidates.map { it.requirementId },
                    synchronizedAt = synchronizedAt,
                ),
            )
        industryIndexPort.synchronize(
            BidNoticeLicenseLimitIndustryIndexSyncCommand(
                bidNoticeIds = currentCandidates.map { it.bidNoticeId }.toSet(),
                synchronizedAt = synchronizedAt,
            ),
        )

        return IndustryInclusionReconciliationResult(
            processedRequirementCount = currentCandidates.size,
            updatedSnapshotCount = snapshotResult.updatedSnapshotCount,
            nextRequirementId = nextRequirementId,
            hasMore = fetchedCandidates.size > command.limit,
        )
    }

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
