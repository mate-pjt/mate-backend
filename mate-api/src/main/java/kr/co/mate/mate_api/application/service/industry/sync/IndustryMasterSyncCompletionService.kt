package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionUseCase
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** 입력 선택→TX 밖 해석→별도 proxied 원자 완료를 연결한다. */
@Service
class IndustryMasterSyncCompletionService(
    private val runs: IndustryMasterSyncRunPort,
    private val preparation: IndustryMasterSyncPreparationService,
    private val finalizer: IndustryMasterSyncCompletionFinalizer,
) : IndustryMasterSyncCompletionUseCase {
    override fun complete(command: IndustryMasterSyncCompletionCommand): IndustryMasterSyncRunResult {
        if (command.syncRunId <= 0 || command.expectedRunRevision < 0) throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        val snapshot = runs.snapshot(command.syncRunId) ?: throw MateException(IndustryErrorCode.INDUSTRY_SYNC_RUN_NOT_FOUND)
        // 응답 유실 뒤 재요청은 이미 저장된 결과를 먼저 돌려준다. 성공한 회차에 새 검산을 적용하지 않는다.
        if (snapshot.run.isPublished) return snapshot.toSyncRunResult()
        if (snapshot.revision != command.expectedRunRevision) throw MateException(IndustryErrorCode.INDUSTRY_SYNC_REVISION_CONFLICT)
        if (snapshot.run.status == "BLOCKED" &&
            snapshot.run.parserContractVersion == "industry-master-v3" &&
            snapshot.run.validationRevision == snapshot.revision
        ) {
            return snapshot.toSyncRunResult()
        }
        val prepared = preparation.prepare(snapshot)
        return finalizer.finalize(command, prepared)
    }
}
