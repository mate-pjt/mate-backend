package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 나라장터 참가가능지역 원문 지역명이 내부 지역 마스터와 어떻게 연결됐는지 나타낸다.
 */
enum class BidNoticeParticipationRegionMappingStatus {
    /** 원문 지역명이 지역 마스터의 공식 전체 이름과 그대로 일치했다. */
    MATCHED_EXACT,

    /** 과거 명칭이나 축약명을 표준 명칭으로 바꾼 뒤 지역 마스터와 일치했다. */
    MATCHED_BY_NORMALIZATION,

    /** 별도 alias 규칙을 통해 지역 마스터와 일치했다. */
    MATCHED_BY_ALIAS,

    /** 후보 region은 찾았지만 추천/검색에서 확정 매칭처럼 쓰기 전에 검토가 필요한 상태다. */
    NEEDS_REVIEW,

    /** 지역 마스터와 연결하지 못해 원문 지역명만 보존한 상태다. */
    UNMATCHED,
}
