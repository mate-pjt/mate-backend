package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailReadUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeNoticesResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 읽는 동안 목록·연결의 시점이 섞이지 않도록 독립 RR을 열며 현재 쓰기 권한을 갱신하지 않는다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
class NaraRangeDetailReadService(
    private val attempts: NaraRangeAttemptPort,
    private val details: NaraRangeDetailReadPort,
) : NaraRangeDetailReadUseCase {
    override fun notices(query: NaraRangeNoticesQuery): NaraRangeNoticesResult {
        if (query.requestId <= 0 ||
            query.targetId <= 0 ||
            query.attemptId <= 0 ||
            query.limit !in 1..1000 ||
            (query.afterBidNoticeId != null && query.afterBidNoticeId <= 0)
        ) {
            fail(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        // 제공된 세 identity가 같은 불변 요청에 속하는지 먼저 확인한다.
        val target = attempts.findTarget(query.targetId) ?: fail(NaraRangeCollectionErrorCode.NOT_FOUND)
        val binding = attempts.findAttempt(query.attemptId) ?: fail(NaraRangeCollectionErrorCode.NOT_FOUND)
        if (binding.targetId != query.targetId ||
            binding.targetIdentity.requestId != query.requestId ||
            target.identity.requestId != query.requestId
        ) {
            fail(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
        if (binding.targetIdentity != target.identity) fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        if (binding.targetIdentity.collectionProfile != NaraRangeCollectionProfile.LIST_WITH_DETAILS) {
            fail(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        val runId = binding.claim?.runId ?: fail(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        val states = details.operations(runId)
        val expected =
            binding.targetIdentity.collectionProfile.expectedOperations(
                binding.targetIdentity.coveragePlan.expectedGroups
                    .map { it.sourceOperation.bidType }
                    .toSet(),
            )
        if (states.size != expected.size || states.map { it.operation }.toSet() != expected.toSet()) {
            fail(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        if (states.single { it.operation == NaraCollectionRunOperation.BID_NOTICE_LIST }.status !=
            NaraCollectionRunOperationStatus.COMPLETED
        ) {
            fail(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
        // 다음 한 행을 확인하되 반환 목록은 요청 상한을 넘지 않는다.
        val rows = details.notices(runId, query.afterBidNoticeId, query.limit + 1)
        val notices = rows.take(query.limit)
        val hasNext = rows.size > query.limit
        return NaraRangeNoticesResult(runId, notices, if (hasNext) notices.last().bidNoticeId else null, hasNext)
    }

    private fun fail(code: NaraRangeCollectionErrorCode): Nothing = throw MateException(code)
}
