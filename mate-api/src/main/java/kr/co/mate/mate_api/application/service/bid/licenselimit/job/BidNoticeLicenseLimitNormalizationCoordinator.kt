package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitDirectNormalizationPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import org.springframework.stereotype.Component

/** 직접 정규화 뒤 snapshot과 최신 검색 색인을 같은 finalizer transaction에서 순서대로 확정한다. */
@Component
class BidNoticeLicenseLimitNormalizationCoordinator(
    private val directNormalizationPort: BidNoticeLicenseLimitDirectNormalizationPort,
    private val inclusionSnapshotPort: BidNoticeLicenseLimitInclusionSnapshotPort,
    private val industryIndexPort: BidNoticeLicenseLimitIndustryIndexPort,
) {
    fun normalize(command: BidNoticeLicenseLimitNormalizeCommand): BidNoticeLicenseLimitNormalizeResult {
        val directResult = directNormalizationPort.normalize(command)
        val derivedCommand = BidNoticeLicenseLimitDerivedDataSyncCommand(command.sourcePayloadId, command.normalizedAt)

        // 파생 행 수는 원문 item 성공·실패 계약과 분리한다.
        inclusionSnapshotPort.synchronize(derivedCommand)
        val indexResult = industryIndexPort.synchronize(derivedCommand)
        return directResult.copy(indexedIndustryCount = indexResult.indexedIndustryCount)
    }
}
