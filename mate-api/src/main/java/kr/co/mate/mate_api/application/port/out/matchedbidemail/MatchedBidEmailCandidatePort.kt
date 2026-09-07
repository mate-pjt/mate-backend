package kr.co.mate.mate_api.application.port.out.matchedbidemail

import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import java.time.Instant

/** 이미 회차에 고정된 공고에 기존 사용자 목록 조건을 적용해 분류별 추천을 조회한다. */
fun interface MatchedBidEmailCandidatePort {
    /**
     * 주어진 ID 집합을 모두 검사한다. 회차 공개 시각 구간은 후보 고정 단계가 소유하며 개인 날짜 조건을 덮어쓰지 않는다.
     * 호출자는 DB 한도를 설정한 계정별 준비 저장 작업 안에서 실행해 무제한 조회로 우회하지 않는다.
     * @param query 회차에 고정된 공고 일부 또는 전체, 조회 당시 개인/회사/빈 조건, 진행 상태의 기준 시각
     * @return 조건을 통과한 분류별 표시 행. 불일치·삭제·미공개뿐이면 빈 목록이며 결과를 임의 LIMIT으로 자르지 않는다.
     * 저장소 오류가 나면 일부 결과를 성공으로 반환하지 않고 호출을 실패시킨다.
     */
    fun find(query: MatchedBidEmailCandidateQuery): List<MatchedBidEmailCard>
}

/** 개인정보가 될 수 있는 필터는 조회에만 사용하고 진단 문자열에서는 숨긴다. */
class MatchedBidEmailCandidateQuery(
    val bidNoticeIds: Set<Long>,
    val filter: PersonalBidNoticeFilter,
    val queriedAt: Instant,
) {
    init {
        require(bidNoticeIds.all { it > 0 }) { "추천 공고 ID는 양수여야 합니다." }
    }

    /** @return 필터 상세 대신 후보 수만 담은 진단 문자열 */
    override fun toString(): String = "MatchedBidEmailCandidateQuery(candidateCount=${bidNoticeIds.size})"
}
