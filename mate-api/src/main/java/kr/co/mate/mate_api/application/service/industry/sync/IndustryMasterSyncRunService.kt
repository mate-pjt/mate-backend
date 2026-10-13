package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunRegistrationResult
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunUseCase
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunSnapshot
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 등록은 V59→run 순서로 직렬화하고 조회는 동일 DB snapshot에서 현재 진도와 마지막 검산을 연결한다. */
@Service
class IndustryMasterSyncRunService(
    private val runs: IndustryMasterSyncRunPort,
    private val clock: Clock,
) : IndustryMasterSyncRunUseCase {
    @Transactional
    override fun register(command: IndustryMasterSyncRunCommand): IndustryMasterSyncRunRegistrationResult {
        if (command.producerRunKey.isBlank() ||
            command.producerRunKey.length > 200 ||
            command.scope != "FULL" ||
            command.firstPageNo != 1 ||
            command.numOfRows !in 1..999 ||
            command.source != "NARA" ||
            command.operation != "getIndstrytyBaseLawrgltInfoList" ||
            !command.requestParams.isObject ||
            command.requestParams.size() != 1 ||
            !command.requestParams.path("type").isString ||
            command.requestParams.path("type").stringValue() != "json"
        ) {
            throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        }
        // 최초 baseline과 producer key 중복 판단이 동시에 바뀌지 않도록 게시와 같은 공통 잠금을 사용한다.
        runs.lockPublicationGuard()
        val existing = runs.findByProducerKey(command.producerRunKey)
        if (existing != null) {
            if (existing.numOfRows != command.numOfRows) throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
            return IndustryMasterSyncRunRegistrationResult(existing.id, existing.producerRunKey, existing.previousAppliedRunId)
        }
        val created = runs.insert(command.producerRunKey, command.numOfRows, runs.latestAppliedRunId(), OffsetDateTime.now(clock))
        return IndustryMasterSyncRunRegistrationResult(created.id, created.producerRunKey, created.previousAppliedRunId)
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun get(syncRunId: Long): IndustryMasterSyncRunResult {
        if (syncRunId <= 0) throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
        return (runs.snapshot(syncRunId) ?: throw MateException(IndustryErrorCode.INDUSTRY_SYNC_RUN_NOT_FOUND)).toSyncRunResult()
    }
}

/** 변경된 Job 이력에 과거 BLOCKED 검산을 적용하지 않으며 미확정 값을 0으로 만들지 않는다. */
internal fun IndustryMasterSyncRunSnapshot.toSyncRunResult(): IndustryMasterSyncRunResult {
    val status = if (run.status == "BLOCKED" && run.validationRevision != revision) "INCOMPLETE" else run.status
    val publication =
        when (status) {
            "INCOMPLETE" -> "WAITING_FOR_RUN"
            "BLOCKED" -> "BLOCKED"
            "APPLIED" -> "COMMITTED"
            "PARTIALLY_APPLIED" -> "PARTIALLY_COMMITTED"
            else -> throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
        }
    val finalKnown = status != "INCOMPLETE"
    val missing = run.expectedPageCount?.minus(sourcePayloadCount)
    if (missing != null &&
        missing < 0 ||
        pendingPayloadCount.toLong() + processedPayloadCount + partiallyProcessedPayloadCount + failedPayloadCount !=
        sourcePayloadCount.toLong()
    ) {
        throw MateException(IndustryErrorCode.INDUSTRY_PROCESSING_HISTORY_INVALID)
    }
    return IndustryMasterSyncRunResult(
        run.id,
        run.producerRunKey,
        revision,
        status,
        publication,
        run.totalCount,
        run.expectedPageCount,
        sourcePayloadCount,
        missing,
        pendingPayloadCount,
        processedPayloadCount,
        partiallyProcessedPayloadCount,
        failedPayloadCount,
        run.finalUnresolvedItemCount.takeIf { finalKnown },
        run.finalDeferredRelationItemCount.takeIf { finalKnown },
        run.resolvedNameCount.takeIf { finalKnown },
        run.addedRelationCount.takeIf { finalKnown },
        run.updatedRelationCount.takeIf { finalKnown },
        run.deactivatedRelationCount.takeIf { finalKnown },
        run.acceptedRelationPairCount.takeIf { finalKnown },
    )
}
