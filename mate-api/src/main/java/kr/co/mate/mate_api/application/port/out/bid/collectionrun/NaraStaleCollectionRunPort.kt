package kr.co.mate.mate_api.application.port.out.bid.collectionrun

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

/** 파이프라인이 끝내지 못하고 남긴 수집 실행을 찾는 persistence port다. */
fun interface NaraStaleCollectionRunPort {
    /**
     * 기준 시각보다 먼저 만들어졌는데 아직 대기·진행 중인 작업을 실행 번호 순으로 조회한다.
     * 범위 수집 시도에 묶인 실행은 전용 복구가 맡으므로 제외한다.
     *
     * @param createdBefore 이 시각보다 먼저 만든 실행만 본다.
     * @param limit 한 번에 가져올 최대 작업 수다.
     */
    fun findOpenOperations(
        createdBefore: OffsetDateTime,
        limit: Int,
    ): List<NaraStaleCollectionRunOperation>
}

/** 오래 끝나지 않은 수집 실행 안의 작업 하나다. */
data class NaraStaleCollectionRunOperation(
    val collectionRunId: Long,
    val operation: NaraCollectionRunOperation,
)
