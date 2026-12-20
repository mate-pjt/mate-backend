package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.ObjectMapper

/** 이미 시작한 시도의 내용을 보관한다. 저장 내용을 읽어 SMTP를 다시 수행하는 복구 기능은 제공하지 않는다. */
@Component
class MatchedBidEmailAttemptSerializer(
    private val mapper: ObjectMapper,
    private val cards: MatchedBidEmailSnapshotSerializer,
) {
    // 카드의 소수 기초금액을 double로 거치지 않고 저장한 숫자 그대로 다시 읽는다. 공용 HTTP mapper 설정은 바꾸지 않는다.
    private val cardReader = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    /**
     * @param payload 이번 시도에 고정된 발신 정보·서비스 원점·전체 표시 카드
     * @return 기존 추천 카드에 발송일과 이 시도에서 확인한 표시 정보를 별도 필드로 더한 JSON. 수신처는 시도의 별도 컬럼에 저장한다.
     * @throws MateException 저장 형식 생성 실패 시 원문과 원인 예외를 숨긴 내부 오류
     */
    fun write(payload: MatchedBidEmailPayload): String =
        try {
            mapper.writeValueAsString(
                mapOf(
                    "schemaVersion" to 1,
                    "from" to payload.from.value,
                    "origin" to payload.origin.value,
                    "deliveryDate" to payload.deliveryDate.toString(),
                    "listings" to payload.listings,
                    "cards" to payload.cards.map { cardReader.readTree(cards.writeCard(it)) },
                ),
            )
        } catch (_: Exception) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "맞춤 공고 이메일 시도 저장 형식이 올바르지 않습니다.")
        }
}
