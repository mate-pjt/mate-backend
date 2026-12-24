package kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence

/**
 * 한 수집 종류가 공고별 실제 시도를 찾는 조회 조각이다.
 *
 * 모든 조각은 공통 조회가 먼저 만드는 `requested`(요청한 수집 실행·종류)와 `terminal_operation`(끝난 수집 작업)을 쓴다.
 *
 * @property supportingCtes `candidates`보다 먼저 필요한 보조 CTE 목록이며 없으면 null이다
 * @property candidates 공고 ID, 필수 항목, 시도 시각, 결과, 근거 종류, 수집 실행 ID, 원본 순서, 원본 ID를 이 순서대로 돌려주는 조회문. 열 이름은 공통 조회가 정한다
 */
internal class PublicationEvidenceSql(
    val supportingCtes: String?,
    val candidates: String,
)
