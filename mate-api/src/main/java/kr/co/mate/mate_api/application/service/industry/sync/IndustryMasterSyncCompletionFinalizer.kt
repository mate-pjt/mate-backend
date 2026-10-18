package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadFailurePort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncPublicationPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncValidation
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** V59→회차→선택 Job→원문→업종→관계 순서로 잠그고 관계/오류/검산/게시 선택을 한 commit에 확정한다. */
@Service
class IndustryMasterSyncCompletionFinalizer(
    private val runs: IndustryMasterSyncRunPort,
    private val jobs: NaraSourcePayloadProcessingJobPort,
    private val publication: IndustryMasterSyncPublicationPort,
    private val failures: IndustrySourcePayloadFailurePort,
    private val clock: Clock,
) {
    /**
     * 준비한 선택과 live 상태를 다시 확인하고 정상 관계 및 최종 오류를 원자적으로 저장한다.
     * @param command 호출자가 고정한 회차와 예상 입력 변경 번호
     * @param prepared TX 밖에서 해석한 원문·관계 차이·오류 위치
     * @return 이미 전체/부분 게시됐으면 예상 번호 검사보다 먼저 저장 결과를 반환한다.
     * 같은 revision의 v3 BLOCKED도 재검산 없이 저장 결과를 반환한다.
     * @throws MateException 입력 선택 변경 I011, 다른 회차 선반영 I012, 준비/저장 모순 I014.
     * DB 오류는 관계·오류·검산·published pointer를 모두 rollback한다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun finalize(
        command: IndustryMasterSyncCompletionCommand,
        prepared: IndustryMasterSyncPrepared,
    ): IndustryMasterSyncRunResult {
        // 공통 게시 잠금 뒤 회차를 잠근다. 이미 게시된 회차의 결과는 다시 쓰지 않는다.
        runs.lockPublicationGuard()
        val run = runs.findById(command.syncRunId, true) ?: throw MateException(IndustryErrorCode.INDUSTRY_SYNC_RUN_NOT_FOUND)
        if (run.isPublished) return snapshot(command.syncRunId)
        if (run.id != prepared.snapshot.run.id || command.expectedRunRevision != prepared.snapshot.revision) conflict()
        // 준비 때 선택한 Job만 먼저 잠근다. 선택 변경 뒤 새 Job을 역순으로 추가 잠그지 않는다.
        prepared.pages.map { it.processingJobId }.distinct().sorted().forEach {
            if (jobs.findStateForUpdate(it) == null) conflict()
        }
        val current = runs.snapshot(run.id) ?: invalid()
        if (current.revision != command.expectedRunRevision) conflict()
        if (run.status == "BLOCKED" && run.parserContractVersion == "industry-master-v3" && run.validationRevision == current.revision) {
            return current.toSyncRunResult()
        }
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
                accepted = prepared.change?.acceptedPairCount,
            )
        // source/관계를 정렬 잠금한 상태가 준비 때와 같을 때만 이미 계산한 차이를 사용한다.
        prepared.publicationState?.let { previous ->
            val state = publication.inspect(prepared.observations, run.previousAppliedRunId, true)
            if (state != previous) conflict()
            val change = prepared.change ?: invalid()
            if (!change.blocked && prepared.status == "READY") {
                publication.apply(run.id, state, change, at)
                validation =
                    validation.copy(
                        status = if (validation.deferred > 0) "PARTIALLY_APPLIED" else "APPLIED",
                        added = change.added.size,
                        updated = change.updated.size,
                        deactivated = change.deactivated.size,
                    )
            }
        }
        if (prepared.status == "READY" && validation.status == "BLOCKED") invalid()
        // 오류를 먼저 추가한 뒤 같은 revision의 summary를 저장해야 DB의 deferred 검산이 성립한다.
        pages.sortedBy { it.id }.forEach { page ->
            failures.save(page.id, page.processingJobId, prepared.failures[page.id].orEmpty(), at, current.revision)
        }
        runs.saveValidation(run.id, validation, at)
        if (validation.status != "BLOCKED") runs.selectPublishedJobs(run.id, pages)
        return snapshot(run.id)
    }

    /** 저장한 결과와 실제 페이지 집계를 같은 TX에서 읽는다. 미검산 값을 0으로 대체하지 않는다. */
    private fun snapshot(id: Long): IndustryMasterSyncRunResult = (runs.snapshot(id) ?: invalid()).toSyncRunResult()

    private fun conflict(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_SYNC_REVISION_CONFLICT)

    private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
}
