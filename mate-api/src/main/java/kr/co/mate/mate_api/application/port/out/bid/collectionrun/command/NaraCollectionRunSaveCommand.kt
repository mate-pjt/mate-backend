package kr.co.mate.mate_api.application.port.out.bid.collectionrun.command

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

/**
 * 나라장터 수집 실행 묶음을 DB에 저장할 때 사용하는 command다.
 */
data class NaraCollectionRunSaveCommand(
    val collectionRunKey: String,
    val collectionMode: NaraCollectionMode,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    val operations: List<NaraCollectionRunOperation>,
    val startedAt: OffsetDateTime,
    val coverage: NaraCollectionCoveragePlan? = null,
)
