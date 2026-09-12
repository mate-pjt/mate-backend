package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePageResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestDetailResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeRequestResult
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRequestLookupPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRequestQueryPort
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 실제 접수 당시 계획과 페이지 전체 수를 같은 읽기 snapshot에서 조합한다. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class NaraRangeCollectionQueryService(
    private val lookup: NaraRangeRequestLookupPort,
    private val queries: NaraRangeRequestQueryPort,
) : NaraRangeCollectionQueryUseCase {
    override fun list(query: NaraRangePageQuery): NaraRangePageResult<NaraRangeRequestResult> {
        validatePage(query)
        return queries.list(query)
    }

    override fun find(query: NaraRangeDetailQuery): NaraRangeRequestDetailResult {
        validatePage(query.targets)
        validatePage(query.intervals)
        if (query.requestId <= 0) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        // 요청 존재를 확인한 뒤 서로 다른 두 페이지를 실제 저장 자료에서 복원한다.
        val request = lookup.findById(query.requestId)?.result ?: throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND)
        val targets = queries.targets(query.requestId, query.targets)
        // 요청 전체가 아니라 각 target 업무에 해당하는 고정 작업 집합과 대조한다.
        targets.items.forEach { target ->
            val expected =
                request.selection.collectionProfile.expectedOperations(
                    target.expectedGroups.map { it.sourceOperation.bidType }.toSet(),
                )
            val actual = target.operations
            if (target.runId == null) {
                if (actual != null) throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            } else if (actual == null ||
                actual.map { it.operation }.toSet() != expected.toSet() ||
                actual.size != expected.size
            ) {
                throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            }
        }
        return NaraRangeRequestDetailResult(
            request,
            targets,
            queries.intervals(query.requestId, query.intervals),
        )
    }

    override fun findByKey(requestKey: String): NaraRangeRequestResult {
        if (!requestKeyPattern.matches(requestKey)) throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        return lookup.findByKey(requestKey)?.result ?: throw MateException(NaraRangeCollectionErrorCode.NOT_FOUND)
    }

    /** offset 계산 overflow와 지나치게 큰 페이지를 SQL에 보내지 않는다. */
    private fun validatePage(query: NaraRangePageQuery) {
        if (query.page < 0 || query.size !in 1..100 || query.page.toLong() * query.size > Int.MAX_VALUE) {
            throw MateException(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
    }

    private val requestKeyPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
}
