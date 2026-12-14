package kr.co.mate.mate_api.adapter.input.web.matchedbidemail

import tools.jackson.databind.annotation.JsonDeserialize
import java.time.OffsetDateTime

/** 수신 ON/OFF만 받는다. 필수 boolean은 문자열·숫자·null·누락의 암묵 변환을 허용하지 않는다. */
data class ChangeMatchedBidEmailSettingRequest(
    @param:JsonDeserialize(using = MatchedBidEmailBooleanDeserializer::class)
    val enabled: Boolean,
)

/** 맞춤 공고 이메일 수신 여부와 마지막 변경 시각이다. 이력이 없으면 시각은 null이다. */
data class MatchedBidEmailSettingResponse(
    val enabled: Boolean,
    val changedAt: OffsetDateTime?,
)
