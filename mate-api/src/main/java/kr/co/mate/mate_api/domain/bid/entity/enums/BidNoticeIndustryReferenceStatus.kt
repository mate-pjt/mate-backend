package kr.co.mate.mate_api.domain.bid.entity.enums

/** 공고 업종 코드가 현재 업종 마스터 또는 과거 공식 포함 관계에 연결된 상태다. */
enum class BidNoticeIndustryReferenceStatus {
    ACTIVE,
    LEGACY_COMPATIBLE,
    UNMAPPED,
}
