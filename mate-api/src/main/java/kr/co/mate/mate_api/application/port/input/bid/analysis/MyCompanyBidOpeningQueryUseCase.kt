package kr.co.mate.mate_api.application.port.input.bid.analysis

/** 로그인한 계정의 회사가 끝난 개찰에서 어땠는지 조회한다. */
fun interface MyCompanyBidOpeningQueryUseCase {
    /**
     * 계정이 지금 소속된 회사의 결과를 찾는다. 개찰 결과는 나라장터에 공개된 자료라 회사 권한은 따로 확인하지 않는다.
     *
     * @param accountId 로그인한 계정 ID
     * @param opening 공고와 그 공고의 개찰 결과 회차
     * @return 회사의 결과. 소속된 회사가 없거나, 회사가 이 개찰에서 가격으로 겨루지 않았으면 null
     * @throws kr.co.mate.mate_api.global.exception.MateException 회차 ID가 양수가 아니면 입력 오류,
     * 공개된 공고의 회차가 아니거나 계산할 수 없는 회차면 조회 대상 없음
     */
    fun getMyCompany(
        accountId: Long,
        opening: BidOpeningQuery,
    ): BidOpeningCompanyResult?
}
