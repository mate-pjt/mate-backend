package kr.co.mate.mate_api.adapter.input.web.bid.analysis.response

/** 로그인한 계정의 회사가 개찰에서 낸 결과다. 회사가 없거나 가격으로 겨루지 않았으면 company가 null이다. */
data class MyCompanyBidOpeningResponse(
    val company: BidOpeningCompanyResponse?,
)
