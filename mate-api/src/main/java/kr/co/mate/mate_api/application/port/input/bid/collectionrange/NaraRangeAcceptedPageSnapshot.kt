package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus

/**
 * 같은 DB snapshot에서 연결 무결성을 확인한 목록 원문 접수 현황이다. 조회 완전성 인증은 아니다.
 * 페이지 부재는 조회 시 커밋된 접수가 없다는 뜻일 뿐, timeout 난 저장이 아직 진행 중이지 않다는 보장이 아니다.
 * 실행권·재호출 허가나 네트워크 exactly-once 보장을 제공하지 않는다.
 */
data class NaraRangeAcceptedPageSnapshot(
    val runId: Long,
    val coveragePlan: NaraCollectionCoveragePlan,
    val operationStatus: NaraCollectionRunOperationStatus,
    val groups: List<NaraRangeAcceptedPageGroupSnapshot>,
)

/** 그룹은 sourceOperation/queryType 이름 순서이며 아직 접수된 페이지가 없으면 pages는 빈 배열이다. */
data class NaraRangeAcceptedPageGroupSnapshot(
    val group: NaraCollectionCoverageGroup,
    val pages: List<NaraRangeAcceptedPage>,
)

/**
 * pageNo 오름차순의 실제 접수 페이지다. 처리 중·실패도 이미 원문이 저장된 페이지로 남긴다.
 * totalCount는 각 응답에 기록된 행 수이며 페이지 사이 값 변경을 합치거나 정상이라고 인증하지 않는다.
 */
data class NaraRangeAcceptedPage(
    val pageNo: Int,
    val totalCount: Long,
    val itemCount: Int,
    val normalizationStatus: NaraSourcePayloadJobStatus,
)
