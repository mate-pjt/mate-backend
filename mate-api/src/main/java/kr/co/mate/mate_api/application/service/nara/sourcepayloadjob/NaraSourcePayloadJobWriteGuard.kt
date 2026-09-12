package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeJobRoutingFacts
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeWriteLinkagePort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobExhaustedCandidateResult
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeLockedWriteContext
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWritePurpose
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.util.UUID

/** 실제 routing 자료를 가진 worker TX 문맥이다. Legacy는 가짜 bound 처리권을 가지지 않는다. */
sealed interface NaraSourcePayloadJobWriteContext {
    val routing: NaraRangeJobRoutingFacts

    /** 명백히 unbound인 job만 기존 handler 실패 정책을 따른다. marker는 현재 TX 수명만 확인한다. */
    data class Legacy(
        override val routing: NaraRangeJobRoutingFacts,
        val marker: TransactionSynchronization,
    ) : NaraSourcePayloadJobWriteContext

    /** bound job의 상위 잠금을 소유한 동일 TX context다. */
    data class Bound(
        override val routing: NaraRangeJobRoutingFacts,
        val fence: NaraRangeLockedWriteContext,
    ) : NaraSourcePayloadJobWriteContext
}

/** Page가 명시한 run/op다. 값 둘 다 null인 standalone Page와 이 필드가 없는 BatchFailure를 구별한다. */
data class NaraSourcePayloadJobDeclaredRun(
    val runId: Long?,
    val operation: NaraCollectionRunOperation?,
)

/** worker의 실제 TX에서 routing과 현재 bound 권한을 연결한다. 파싱·job 잠금·상태 변경은 호출자가 소유한다. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
class NaraSourcePayloadJobWriteGuard(
    private val links: NaraRangeWriteLinkagePort,
    private val fence: NaraRangeWriteFenceService,
) {
    /**
     * 서버 최초 선점에 필요한 상위 권한을 얻는다.
     * @param jobId 실제 job ID다.
     * @return job 자체 부재는 null, 명백한 unbound는 Legacy, bound는 실제 owner 문맥이다.
     * @throws MateException 손상/만료/잘못된 TX는 no-write 예외이며 기술적 처리 실패로 재분류하지 않는다.
     */
    fun beginClaim(jobId: Long): NaraSourcePayloadJobWriteContext? = begin(jobId, null, NaraRangeWritePurpose.SERVER_JOB_CLAIM)

    /**
     * 파싱 전에 얻은 owner를 현재 persisted 소속과 다시 대조한다.
     * @param claim 원래 worker가 가진 token과 서버 owner다. 실제 job 잠금 결과를 대신하지 않는다.
     * @return job 부재는 null이며 bound의 owner 누락은 정상 legacy가 아니다.
     * @throws MateException 처리권 거절은 NRC015이며 밖으로 전파해 현재 TX를 rollback한다.
     */
    fun beginOwned(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobWriteContext? =
        begin(claim.jobId, claim.rangeOwnership, NaraRangeWritePurpose.OWNED_WRITE)

    /**
     * 서버의 최대 시도 소진 확정에 필요한 현재 권한을 얻는다. 만료 정리 우회 권한이 아니다.
     * @param jobId 실제 복구 후보 ID다.
     * @return job 부재는 null이며 bound는 최초 선점과 같은 lease/hard/reset 조건을 적용한다.
     * @throws MateException 거절은 원천 실패 확정이 아니며 현재 TX 전체 rollback 대상이다.
     */
    fun beginExhausted(jobId: Long): NaraSourcePayloadJobWriteContext? = begin(jobId, null, NaraRangeWritePurpose.SERVER_EXHAUSTED_RECOVERY)

    /**
     * 현재 token으로 잠근 실제 job만 이후 쓰기의 권위로 반환한다.
     * @param context job 잠금 전에 얻은 실제 routing과 상위 권한이다.
     * @param actualClaim conditional UPDATE returning 또는 findClaimForUpdate의 실제 반환값이다.
     * @param expectedProcessingToken 위 실제 SQL 호출에 사용한 token이다.
     * @return 실제 DB 필드와 서버 owner를 결합한 값이며 호출자 claim의 필드를 복사하지 않는다.
     * @throws MateException token/소속 불일치는 예외로 전파해 선행 UPDATE도 rollback한다.
     */
    fun verifyLockedClaim(
        context: NaraSourcePayloadJobWriteContext,
        actualClaim: NaraSourcePayloadJobClaimResult,
        expectedProcessingToken: UUID,
    ): NaraSourcePayloadJobClaimResult {
        verifyRouting(context)
        if (actualClaim.processingToken != expectedProcessingToken || actualClaim.status != NaraSourcePayloadJobStatus.PROCESSING) fenced()
        verifyJobIdentity(context, actualClaim.jobId, actualClaim.collectionRunId, actualClaim.payloadType, actualClaim.collectionOperation)
        if (context is NaraSourcePayloadJobWriteContext.Bound) {
            fence.verifyLockedJob(context.fence, actualClaim)
        }
        return actualClaim.copy(rangeOwnership = (context as? NaraSourcePayloadJobWriteContext.Bound)?.fence?.ownership)
    }

    /**
     * 소진 후보는 token을 새로 만들지 않고 기존 FOR UPDATE의 실제 후보를 대조한다.
     * @param context 후보 잠금 전에 얻은 현재 권한이다.
     * @param actualCandidate 기존 소진 조건으로 잠근 실제 DB 반환값이다.
     * @throws MateException 소속이나 현재 권한이 달라지면 전체 rollback한다.
     */
    fun verifyLockedExhausted(
        context: NaraSourcePayloadJobWriteContext,
        actualCandidate: NaraSourcePayloadJobExhaustedCandidateResult,
    ) {
        verifyRouting(context)
        verifyJobIdentity(
            context,
            actualCandidate.jobId,
            actualCandidate.collectionRunId,
            actualCandidate.payloadType,
            actualCandidate.collectionOperation,
        )
        if (context is NaraSourcePayloadJobWriteContext.Bound) fence.verifyLockedJob(context.fence, actualCandidate)
    }

    /**
     * Page/BatchFailure 모두 실제 raw ID를 검산하고 Page만 명시된 run/op도 대조한다.
     * @param context 같은 TX의 현재 worker 소속이다.
     * @param actualClaim token으로 잠금 확인한 실제 job이다.
     * @param sourcePayloadId TX 밖 준비 결과의 원문 ID다.
     * @param declaredPageRun Page가 명시한 nullable run/op이며 BatchFailure만 이 객체 자체가 null이다.
     * @throws MateException 다른 raw/run의 준비 결과면 NRC010으로 거절하고 어떤 공고·실패행도 저장하지 않는다.
     */
    fun verifyListPrepared(
        context: NaraSourcePayloadJobWriteContext,
        actualClaim: NaraSourcePayloadJobClaimResult,
        sourcePayloadId: Long,
        declaredPageRun: NaraSourcePayloadJobDeclaredRun?,
    ) {
        verifyRouting(context)
        val route = context.routing
        if (route.payloadType != NaraSourcePayloadType.BID_NOTICE_LIST ||
            route.sourcePayloadId != sourcePayloadId ||
            route.rawDeleted ||
            actualClaim.collectionRunId != route.runId ||
            actualClaim.collectionOperation != route.operation
        ) {
            invalid()
        }
        if (declaredPageRun != null &&
            (declaredPageRun.runId != actualClaim.collectionRunId || declaredPageRun.operation != actualClaim.collectionOperation)
        ) {
            invalid()
        }
    }

    /**
     * 실제 모든 job/notice/알림 저장 뒤 반환 직전에 현재 권한을 마지막으로 검산한다.
     * @param context 같은 실제 TX의 worker 문맥이다. 거절을 catch하여 정상 반환하면 안 된다.
     * @throws MateException stale/손상/잘못된 TX는 선행 저장 전체를 rollback하는 예외다.
     */
    fun finish(context: NaraSourcePayloadJobWriteContext) {
        verifyRouting(context)
        if (context is NaraSourcePayloadJobWriteContext.Bound) fence.verifyBeforeFinish(context.fence)
    }

    /**
     * 상세의 정상 정규화 입력이 잠긴 job의 실제 전용 원문에서 만들어졌는지 확인한다.
     * @param context 원문 해석 후 상위 잠금을 다시 확보한 같은 transaction 문맥이다.
     * @param payloadType typed 준비 결과가 선언한 원문 종류다.
     * @param sourcePayloadId 정상 정규화 입력의 원문 ID다. 본문을 적용하지 않는 전체 해석 실패만 null이다.
     * @throws MateException bound 원문 종류·ID·삭제 상태가 다르면 저장 전 NRC010으로 거절한다.
     */
    fun verifyDetailPrepared(
        context: NaraSourcePayloadJobWriteContext,
        payloadType: NaraSourcePayloadType,
        sourcePayloadId: Long?,
    ) {
        verifyRouting(context)
        if (context is NaraSourcePayloadJobWriteContext.Bound &&
            (
                context.routing.payloadType != payloadType ||
                    context.routing.rawDeleted ||
                    (sourcePayloadId != null && context.routing.sourcePayloadId != sourcePayloadId)
            )
        ) {
            invalid()
        }
    }

    /** raw 누락 자체가 아닌 실제 두 run의 binding을 보고 명백한 legacy만 기존 처리 경로로 보낸다. */
    private fun begin(
        jobId: Long,
        owner: NaraRangeWriteOwnership?,
        purpose: NaraRangeWritePurpose,
    ): NaraSourcePayloadJobWriteContext? {
        val route = links.findJobRouting(jobId) ?: return null
        if (bound(route)) {
            return NaraSourcePayloadJobWriteContext.Bound(route, fence.beginForJob(jobId, owner, purpose))
        }
        if (owner != null) fenced()
        val marker = object : TransactionSynchronization {}
        TransactionSynchronizationManager.registerSynchronization(marker)
        return NaraSourcePayloadJobWriteContext.Legacy(route, marker)
    }

    /** 이미 job을 잠근 뒤 소속이 바뀌었으면 상위 잠금을 역순 획득하지 않고 즉시 rollback한다. */
    private fun verifyRouting(context: NaraSourcePayloadJobWriteContext) {
        if (context is NaraSourcePayloadJobWriteContext.Legacy &&
            TransactionSynchronizationManager.getSynchronizations().none { it === context.marker }
        ) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
        }
        val current = links.findJobRouting(context.routing.jobId) ?: invalid()
        if (current != context.routing || bound(current) != (context is NaraSourcePayloadJobWriteContext.Bound)) invalid()
    }

    /** 존재하는 raw와 job의 run이 다르면 정상 legacy로 분류하지 않는다. source enum 파싱은 기존 handler 책임이다. */
    private fun bound(route: NaraRangeJobRoutingFacts): Boolean {
        if (route.sourcePayloadId != null &&
            (
                route.rawRunId != route.runId ||
                    route.rawOperation != route.operation?.name ||
                    (route.operation != null && route.payloadType.name != route.operation.name)
            )
        ) {
            invalid()
        }
        val run = route.runId?.let { links.findRunLink(it) ?: invalid() } ?: return false
        if (run.attemptId == null && run.reservedRunKey) invalid()
        return run.attemptId != null
    }

    /** 실제 잠긴 결과가 처음 확인한 job 종류와 run 소속을 그대로 가리켜야 한다. */
    private fun verifyJobIdentity(
        context: NaraSourcePayloadJobWriteContext,
        jobId: Long,
        runId: Long?,
        type: NaraSourcePayloadType,
        operation: NaraCollectionRunOperation?,
    ) {
        val expected = context.routing
        if (jobId != expected.jobId || runId != expected.runId || type != expected.payloadType || operation != expected.operation) invalid()
    }

    private fun fenced(): Nothing = throw MateException(NaraRangeCollectionErrorCode.WRITE_FENCED)

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
