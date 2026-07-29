package kr.co.mate.mate_api.domain.nara.entity.enums

/** 나라장터 공고 목록 API의 공식 조회 기준이다. */
enum class NaraBidNoticeQueryType(
    val inqryDiv: String,
) {
    REGISTERED_AT("1"),
    BID_NOTICE_NO("2"),
    CHANGED_AT("3"),
    ;

    companion object {
        /** 나라장터 공식 inqryDiv 값을 내부 조회 기준으로 변환한다. */
        fun fromInqryDiv(inqryDiv: String): NaraBidNoticeQueryType? = entries.firstOrNull { it.inqryDiv == inqryDiv }
    }
}
