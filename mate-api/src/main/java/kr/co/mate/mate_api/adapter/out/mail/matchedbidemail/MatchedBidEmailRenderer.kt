package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.springframework.stereotype.Component
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 보관된 추천 카드만 HTML·일반 텍스트로 표시한다. 외부 제목·기관명·분류를 HTML 문법으로 해석하지 않는다. */
@Component
class MatchedBidEmailRenderer {
    /**
     * @param payload 시작 시 고정된 공개 카드와 검증된 서비스 원점
     * @return 전체 공고 수와 번호가 확인된 분류 수를 구별한 본문. 모든 카드에 공고 링크, 확인된 분류에만 분류 query를 붙인다.
     */
    fun render(payload: MatchedBidEmailPayload): MatchedBidEmailBody {
        val count = payload.cards.sumOf { card -> card.classifications.count { it.bidClsfcNo != null } }
        val title = "맞춤 공고 ${payload.cards.size}건"
        val summary = "공고 ${payload.cards.size}건 · 번호가 확인된 추천 분류 ${count}개"
        val text = StringBuilder(summary).append("\n\n")
        val html = StringBuilder("<html><body><h1>").append(summary).append("</h1>")
        payload.cards.forEach { card ->
            html.append("<article><h2>").append(escape(card.noticeName)).append("</h2>")
            text.append(card.noticeName).append('\n')
            val noticeLink = "${payload.origin.value}/bids/${card.bidNoticeId}"
            html.append("<p><a href=\"").append(escape(noticeLink)).append("\">공고 상세 보기</a></p>")
            text.append("공고 상세 보기: ").append(noticeLink).append('\n')
            val details =
                listOf(
                    "공고 종류: ${card.bidType.description}",
                    "기관: ${card.demandAgencyName ?: "미확인"}",
                    "입찰 마감: ${card.bidEndAt?.let { KST_TIME.format(it) } ?: "미확인"}",
                    "추정 가격: ${money(card.estimatedPrice)}",
                )
            details.forEach { detail ->
                html.append("<p>").append(escape(detail)).append("</p>")
                text.append(detail).append('\n')
            }
            html.append("<ul>")
            card.classifications.forEach { classification ->
                val number = classification.bidClsfcNo
                val classLabel =
                    if (number == null && card.bidType == BidType.CONSTRUCTION) {
                        "공고 전체"
                    } else {
                        "분류: ${number ?: "미확인"}"
                    }
                val label = "$classLabel · 기초금액: ${money(classification.baseAmount)}"
                html.append("<li>").append(escape(label))
                text.append(label)
                if (number != null) {
                    val link = "${payload.origin.value}/bids/${card.bidNoticeId}?bidClsfcNo=${URLEncoder.encode(
                        number,
                        StandardCharsets.UTF_8,
                    )}"
                    html.append(" <a href=\"").append(escape(link)).append("\">상세 보기</a>")
                    text.append(" ").append(link)
                }
                html.append("</li>")
                text.append('\n')
            }
            html.append("</ul></article>")
            text.append('\n')
        }
        return MatchedBidEmailBody(title, text.toString(), html.append("</body></html>").toString())
    }

    /** 텍스트와 따옴표 속성 양쪽에서 외부 문자열이 태그·새 속성을 만들지 못하게 한다. */
    private fun escape(value: String): String =
        value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    /** 저장 금액을 변경하지 않고 원 단위 자리 구분만 적용한다. null은 0원이 아니라 미확인이다. */
    private fun money(value: Long?): String = value?.let { "${NumberFormat.getIntegerInstance(Locale.KOREA).format(it)}원" } ?: "미확인"

    companion object {
        private val KST_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'KST'", Locale.KOREA).withZone(ZoneId.of("Asia/Seoul"))
    }
}

/** 같은 카드 전체를 표현한 대체 본문들이다. 자동 진단 문자열에 외부 내용을 포함하지 않는다. */
class MatchedBidEmailBody(
    val subject: String,
    val text: String,
    val html: String,
)
