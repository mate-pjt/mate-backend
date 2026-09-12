package kr.co.mate.mate_api.application.port.input.bid.collectioncoverage

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 2000~9998년 서울 날짜의 양 끝을 포함하는 최대 93일 조회다. 업무를 생략하면 지원하는 세 업무를 모두 선택한다.
 * 연도 경계는 고정 48칸과 4자리 날짜의 안전한 표현 범위이며, 원천 API가 그 기간의 자료를 제공한다는 보장은 아니다.
 */
data class NaraCoverageQuery(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val businessType: BidType? = null,
) {
    init {
        if (ChronoUnit.DAYS.between(startDate, endDate) !in 0..92 || startDate.year !in 2000..9998 || endDate.year !in 2000..9998) {
            throw MateException(NaraCollectionCoverageErrorCode.INVALID_QUERY)
        }
    }

    val expectedGroups: Set<NaraCollectionCoverageGroup> =
        NaraSourceOperation.entries
            .filter { businessType == null || it.bidType == businessType }
            .flatMap { operation ->
                listOf(NaraBidNoticeQueryType.REGISTERED_AT, NaraBidNoticeQueryType.CHANGED_AT)
                    .map { NaraCollectionCoverageGroup(operation, it) }
            }.toSet()
}

/** 실제 관리 구간과 저장된 그룹 인증을 합쳐 읽는 관리자 조회 경계다. 조회는 인증을 새로 쓰지 않는다. */
interface NaraCoverageQueryUseCase {
    /**
     * 날짜별 목록 근거 요약을 반환한다. MISSING은 공고 유실이 아닌 검증 근거 부족이다.
     * @param query 서울 날짜의 양 끝 포함 범위와 선택 업무
     * @return 매 날짜의 요약. 상세 확보의 UNKNOWN/null은 미확인이며 0건이 아니다.
     * @throws MateException 저장 행 또는 결과 참조 상한 초과 시 범위를 좁혀야 하며 일부 성공 결과는 반환하지 않는다.
     */
    fun getRange(query: NaraCoverageQuery): NaraCoverageRangeResult

    /**
     * 하루를 48개 표시 칸으로 자르고 실제 근거·실행을 직접 제공한다. 표시 칸은 실행을 생성하지 않는다.
     * @param query 시작일과 종료일이 같은 서울 날짜와 선택 업무
     * @return 48칸과 해당 날짜의 인증 목록. 빈 evidence는 인증 행이 없다는 뜻이다.
     * @throws MateException 하루가 아니거나 조회 상한을 넘으면 입력·범위 축소 오류를 낸다.
     */
    fun getDay(query: NaraCoverageQuery): NaraCoverageDayResult
}
