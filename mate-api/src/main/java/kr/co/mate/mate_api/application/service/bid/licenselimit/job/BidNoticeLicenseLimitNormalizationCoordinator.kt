package kr.co.mate.mate_api.application.service.bid.licenselimit.job

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitDirectNormalizationPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import org.springframework.stereotype.Component

/** 직접 정규화 뒤 포함 관계 snapshot만 준비하고 공식 publication과 검색 색인은 completion에 맡긴다. */
@Component
class BidNoticeLicenseLimitNormalizationCoordinator(
    private val directNormalizationPort: BidNoticeLicenseLimitDirectNormalizationPort,
    private val inclusionSnapshotPort: BidNoticeLicenseLimitInclusionSnapshotPort,
) {
    fun normalize(command: BidNoticeLicenseLimitNormalizeCommand): BidNoticeLicenseLimitNormalizeResult {
        val directResult = directNormalizationPort.normalize(command)
        val derivedCommand = BidNoticeLicenseLimitDerivedDataSyncCommand(command.sourcePayloadId, command.normalizedAt)

        inclusionSnapshotPort.synchronize(derivedCommand)
        return directResult
    }
}
