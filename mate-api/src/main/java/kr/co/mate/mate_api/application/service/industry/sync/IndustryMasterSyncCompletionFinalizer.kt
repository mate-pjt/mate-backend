package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncValidation
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.domain.industry.IndustryInclusionRelationSetPolicy
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** V59→회차→선택 Job→원문→업종→관계 순서로 잠그고 게시 이력을 같은 commit으로 확정한다. */
@Service
class IndustryMasterSyncCompletionFinalizer(
    private val runs: IndustryMasterSyncRunPort,
    private val jobs: NaraSourcePayloadProcessingJobPort,
    private val publication: IndustryMasterSyncPublicationPort,
    private val clock: Clock,
) {
    /**
     * 준비한 선택을 다시 확인하고 검산 결과 또는 완전한 관계 차이를 저장한다.
     * @param command 호출자가 승인한 회차와 입력 변경 번호
     * @param prepared TX 밖에서 만든 고정 파서·원문 선택과 관측
     * @return 원자 확정한 결과. 이미 APPLIED이면 예상 번호 검사보다 먼저 기존 결과를 반환한다.
     * @throws MateException 입력 선택 변경 I011, 다른 회차 선반영 I012, 저장 모순 I014.
     * DB 오류는 전파하여 관계·회차·published pointer를 모두 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        command: IndustryMasterSyncCompletionCommand,
        prepared: IndustryMasterSyncPrepared,
    ): IndustryMasterSyncRunResult {
        runs.lockPublicationGuard()
        val run = runs.findById(command.syncRunId, true) ?: throw MateException(IndustryErrorCode.INDUSTRY_SYNC_RUN_NOT_FOUND)
        if (run.status == "APPLIED") return snapshot(command.syncRunId)
        if (run.id != prepared.snapshot.run.id || command.expectedRunRevision != prepared.snapshot.revision) conflict()
        // 먼저 준비 때 선택한 Job만 잠근다. current가 바뀌었으면 새 Job을 역순으로 추가 잠그지 않는다.
        prepared.pages.map { it.processingJobId }.distinct().sorted().forEach {
            if (jobs.findStateForUpdate(it) == null) conflict()
        }
        val current = runs.snapshot(run.id) ?: invalid()
        if (current.revision != command.expectedRunRevision) conflict()
        val pages = runs.pages(run.id, true)
        if (pages != prepared.pages ||
            pages.industryManifestDigest() != prepared.manifestDigest ||
            pages.any { it.publishedProcessingJobId != null }
        ) {
            conflict()
        }
        if (runs.latestAppliedRunId() != run.previousAppliedRunId) throw MateException(IndustryErrorCode.INDUSTRY_SYNC_BASELINE_CONFLICT)
        if (prepared.status == "INCOMPLETE") return current.toSyncRunResult()
        val at = OffsetDateTime.now(clock)
        var validation =
            IndustryMasterSyncValidation(
                "BLOCKED",
                current.revision,
                prepared.manifestDigest,
                prepared.unresolved ?: invalid(),
                prepared.deferred ?: invalid(),
                prepared.resolvedNames ?: invalid(),
            )
        // 준비에서 참조한 관계·삭제 근거는 source 전체를 정렬 잠근 뒤 다시 읽는다.
        prepared.publicationState?.let { previous ->
            val state = publication.inspect(prepared.observations, run.previousAppliedRunId, true)
            if (state != previous) conflict()
            val change =
                IndustryInclusionRelationSetPolicy.compare(
                    prepared.observations,
                    state.active,
                    state.unavailableSources,
                    state.unverifiedDeletedPairs,
                )
            if (!change.blocked && prepared.status == "READY") {
                publication.apply(run.id, state, change, at)
                validation =
                    validation.copy(
                        status = "APPLIED",
                        added = change.added.size,
                        updated = change.updated.size,
                        deactivated = change.deactivated.size,
                    )
            }
        }
        if (prepared.status == "READY" && validation.status != "APPLIED") invalid()
        runs.saveValidation(run.id, validation, at)
        if (validation.status == "APPLIED") runs.selectPublishedJobs(run.id, pages)
        return snapshot(run.id)
    }

    /** 성공/차단 저장 뒤 같은 TX에서 실제 최종 집계를 읽어 외부 응답을 만든다. */
    private fun snapshot(id: Long): IndustryMasterSyncRunResult = (runs.snapshot(id) ?: invalid()).toSyncRunResult()

    private fun conflict(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_SYNC_REVISION_CONFLICT)

    private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
}
