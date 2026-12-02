package kr.co.mate.mate_api.application.port.input.bid.collectionrun

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import java.time.OffsetDateTime

/**
 * Airflow가 나라장터 수집 실행 묶음을 만들 때 application service에 전달하는 값이다.
 */
data class NaraCollectionRunCreateCommand(
    val collectionRunKey: String,
    val collectionMode: NaraCollectionMode,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    val operations: List<NaraCollectionRunOperation>,
    val coverage: NaraCollectionCoveragePlanCommand? = null,
)
