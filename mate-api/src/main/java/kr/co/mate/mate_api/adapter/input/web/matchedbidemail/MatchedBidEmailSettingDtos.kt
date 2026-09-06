package kr.co.mate.mate_api.adapter.input.web.matchedbidemail

import tools.jackson.databind.annotation.JsonDeserialize

/** 수신 ON/OFF만 받는다. 필수 boolean은 문자열·숫자·null·누락의 암묵 변환을 허용하지 않는다. */
data class ChangeMatchedBidEmailSettingRequest(
    @param:JsonDeserialize(using = MatchedBidEmailBooleanDeserializer::class)
    val enabled: Boolean,
)

/** 설정 응답의 enabled=false는 맞춤 공고 이메일 수신 OFF를 뜻한다. */
data class MatchedBidEmailSettingResponse(
    val enabled: Boolean,
)
