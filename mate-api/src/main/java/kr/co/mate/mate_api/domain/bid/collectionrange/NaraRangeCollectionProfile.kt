package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** 요청에 고정된 수집 목적이다. 목록 인증과 상세 확보 결과를 같은 성공으로 합치지 않는다. */
enum class NaraRangeCollectionProfile {
    LIST_ONLY,
    LIST_WITH_DETAILS,
    ;

    /**
     * 목록 인증을 상세 확보로 오해하지 않는 접수 모드인지 판단한다.
     * @param mode 목록 인증 구간을 제외하거나 강제로 다시 수집할지의 선택이다.
     * @return 상세 포함은 FORCE만 true이며 목록 전용은 두 모드 모두 true다.
     */
    fun permits(mode: NaraRangeRequestMode): Boolean = this == LIST_ONLY || mode == NaraRangeRequestMode.FORCE

    /**
     * 선택 업무에서 실제 지원하는 실행 단계를 고정 순서로 만든다.
     * A값은 기초금액 단계에 포함되며 구매품목은 물품·용역에서만 수집한다.
     * 이 목록은 수행 계획이지 각 공고의 상세 값이 공개되었다는 보증이 아니다.
     * @param businessTypes 요청의 목록 조회 그룹에서 얻은 업무 집합이다.
     * @return 목록 전용은 목록 단계 하나, 상세 포함은 지원하는 후속 단계까지 반환한다.
     * @throws IllegalArgumentException 업무가 비어 있으면 실제 수집 대상을 정할 수 없어 거절한다.
     */
    fun expectedOperations(businessTypes: Set<BidType>): List<NaraCollectionRunOperation> {
        require(businessTypes.isNotEmpty()) { "수집 업무는 하나 이상이어야 합니다." }
        if (this == LIST_ONLY) return listOf(NaraCollectionRunOperation.BID_NOTICE_LIST)
        return buildList {
            add(NaraCollectionRunOperation.BID_NOTICE_LIST)
            add(NaraCollectionRunOperation.LICENSE_LIMIT)
            add(NaraCollectionRunOperation.PARTICIPATION_REGION)
            add(NaraCollectionRunOperation.BASE_AMOUNT)
            if (businessTypes.any { it == BidType.GOODS || it == BidType.SERVICE }) {
                add(NaraCollectionRunOperation.PURCHASE_ITEM)
            }
            add(NaraCollectionRunOperation.BID_RESULT)
        }
    }
}
