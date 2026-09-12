package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import java.time.Instant

/** 실제 source/최종 정규화 실패만 FAILED다. polling 소진·정규화 대기·dispatch 실패는 이 이력에 넣지 않는다. */
enum class NaraRangePolicyEventType { FAILED, VERIFIED_SUCCESS, ADMIN_RESUMED }

/**
 * 서버가 수락한 불변 구간 이력이다. eventId는 식별자일 뿐 순서가 아니다.
 * policySequence는 같은 group 잠금 안에서 확정하며 증가시킨 서버 수락 순서다. PK·UUID·timestamp로 대체하지 않는다.
 * confirmedAt은 최초 서버 확정 시각이고, 성공의 window/group은 실제 인증 범위여야 한다.
 * ADMIN_RESUMED는 attemptId가 null인 독립 event이며 다른 재개와 같은 attempt로 묶지 않는다.
 * 이 순수 모델은 DB 잠금·인증 행 존재를 입증하지 않는다. 호출자가 실제 저장 경계에서 보장해야 한다.
 */
data class NaraRangePolicyEvent(
    val eventId: String,
    val policySequence: Long,
    val group: NaraCollectionCoverageGroup,
    val window: NaraCoverageInterval,
    val type: NaraRangePolicyEventType,
    val confirmedAt: Instant,
    val attemptId: Long? = null,
    val verificationId: String? = null,
)
