package kr.co.mate.mate_api.application.service.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeRequest
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeResult
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeUseCase
import kr.co.mate.mate_api.application.port.out.deployment.CutoverProbeSnapshotPort

/** 세대 쌍을 정확한 schema로 연결한 뒤 읽기 전용 집계 결과를 돌려준다. */
class CutoverProbeService(
    private val snapshots: CutoverProbeSnapshotPort,
) : CutoverProbeUseCase {
    override fun probe(request: CutoverProbeRequest): CutoverProbeResult {
        // 같은 세대도 과거 legacy/v2 작업을 검사한다. 실패한 전환의 schema를 자동 채택하지 않는다.
        if (request.toWriterEpoch != 1 || request.fromWriterEpoch !in 0..1) {
            throw CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_UNSUPPORTED_CONTRACT)
        }
        val count = snapshots.countIncompatibleNonterminal(if (request.fromWriterEpoch == 0) 128 else 129)
        if (count < 0) throw CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_INCONSISTENT_HISTORY)
        return CutoverProbeResult(request, count)
    }
}
