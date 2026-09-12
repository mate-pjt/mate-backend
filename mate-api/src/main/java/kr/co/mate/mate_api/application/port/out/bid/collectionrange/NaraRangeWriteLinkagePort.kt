package kr.co.mate.mate_api.application.port.out.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.Instant

/** 실제 JDBC 연결의 모드다. Spring의 null isolation metadata를 RC라고 추정하지 않는다. */
data class NaraRangeWriteTransactionMode(
    val readCommitted: Boolean,
    val readOnly: Boolean,
    val autoCommit: Boolean,
)

/** 삭제를 숨기지 않은 실제 run과 한 개의 attempt 연결이다. bound 여부는 attemptId로 판단한다. */
data class NaraRangeRunWriteLink(
    val runId: Long,
    val attemptId: Long?,
    val targetId: Long?,
    val reservedRunKey: Boolean,
    val windowStart: Instant?,
    val windowEnd: Instant?,
    val listStatus: NaraCollectionRunOperationStatus?,
    val runStatus: NaraCollectionRunStatus,
)

/** 실제 job와 종류별 전용 원문의 최소 연결이다. sourceOperation은 LIST에서만 사용하며 requestKey/JSON/행 배열은 포함하지 않는다. */
data class NaraRangeJobWriteLink(
    val jobId: Long,
    val runId: Long?,
    val payloadType: NaraSourcePayloadType,
    val operation: NaraCollectionRunOperation?,
    val sourcePayloadId: Long?,
    val sourceOperation: NaraSourceOperation?,
    val queryType: NaraBidNoticeQueryType?,
    val pageNo: Int?,
    val itemCount: Int,
)

/** legacy handler의 raw 파싱 오류 의미를 선점하지 않고 실제 run 소속만 검산할 최소 routing 자료다. */
data class NaraRangeJobRoutingFacts(
    val jobId: Long,
    val runId: Long?,
    val payloadType: NaraSourcePayloadType,
    val operation: NaraCollectionRunOperation?,
    val sourcePayloadId: Long?,
    val rawRunId: Long?,
    val rawOperation: String?,
    val rawDeleted: Boolean,
)

/** 실제 쓰기 transaction에서 필요한 연결 사실만 읽는다. 잠금·정책·Clock을 소유하지 않는다. */
interface NaraRangeWriteLinkagePort {
    /**
     * 원문 본문이나 source enum 해석 없이 실제 job/run 및 해당 종류 전용 raw 소속을 읽는다.
     * @param jobId worker가 처리하려는 실제 job이다.
     * @return job이 없거나 삭제됐으면 null이다. raw 없음/삭제는 표시만 하며 legacy 판정은 호출자가 run binding까지 대조한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 중복 job/raw 또는 job 종류 손상은 NRC010이다.
     */
    fun findJobRouting(jobId: Long): NaraRangeJobRoutingFacts?

    /**
     * 현재 transaction에 연결된 JDBC mode를 읽는다.
     * @return 실제 READ_COMMITTED 여부, readOnly 및 autoCommit이다. 격리를 바꾸거나 새 transaction을 만들지 않는다.
     */
    fun transactionMode(): NaraRangeWriteTransactionMode

    /**
     * run과 기존 attempt 연결을 ID 하나로 읽는다.
     * @param runId 요청 또는 실제 job에서 얻은 run ID다.
     * @return 행이 없으면 null이며 attempt 없는 정상 legacy도 반환한다. reservedRunKey만으로 bound를 만들지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 삭제·중복·enum·연결 손상은 NRC010이다.
     */
    fun findRunLink(runId: Long): NaraRangeRunWriteLink?

    /**
     * job와 해당 종류 전용 raw의 실제 연결을 ID 하나로 검산한다.
     * @param jobId 원문 본문을 읽지 않고 확인할 실제 Job이다.
     * @return job 자체가 없으면 null이다. raw 없음/삭제/교차 연결은 정상 부재가 아니다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 삭제·고아·교차 연결·종류 손상은 NRC010이다.
     */
    fun findJobLink(jobId: Long): NaraRangeJobWriteLink?
}
