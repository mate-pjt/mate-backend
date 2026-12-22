package kr.co.mate.mate_api.adapter.out.mail.matchedbidemail

import kr.co.mate.mate_api.adapter.out.mail.transport.InlinePng
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 발송 시 고정한 추천 카드와 공개 표시 정보를 HTML·일반 텍스트로 작성한다. 외부 문자열은 HTML 문법으로 해석하지 않는다. */
@Component
class MatchedBidEmailRenderer {
    /**
     * @param payload 시작 시 고정된 공개 카드와 검증된 서비스 원점
     * @return 전체 공고 수와 번호가 확인된 분류 수를 구별한 본문. 모든 카드에 공고 링크, 확인된 분류에만 분류 query를 붙인다.
     */
    fun render(payload: MatchedBidEmailPayload): MatchedBidEmailBody {
        val date = DELIVERY_DATE.format(payload.deliveryDate)
        val title = "[메이트] $date 나에게 딱 맞는 공고"
        val listLink = "${payload.origin.value}/bids"
        val total = "총 ${payload.cards.size}개"
        val nameLabel = if (payload.cards.all { it.bidType == BidType.CONSTRUCTION }) "공사명" else "공고명"
        val text = StringBuilder("$title\n\n오늘의 매칭 공고\n$total\n\n$nameLabel\t유형\t지역\t마감\n")
        val html = StringBuilder(header(title, total, nameLabel))

        // 요약은 공고당 한 행이다. 여러 분류가 있는 공고도 제목과 전체 개수는 한 번만 표시한다.
        for (card in payload.cards) {
            val listing = payload.listings[card.bidNoticeId]
            val number = listing?.noticeNumber ?: "-"
            val region = listing?.region ?: "-"
            val deadline = card.bidEndAt?.let(SHORT_TIME::format) ?: "미확인"
            val link = "$listLink/${card.bidNoticeId}"
            text.append("${card.noticeName} ($number)\t${card.bidType.description}\t$region\t$deadline\n공고 상세 보기: $link\n")
            html.append(row(card, number, region, deadline, link))
        }
        html.append(footer(listLink))
        text.append("\n맞춤공고 확인하기: $listLink\n\n$GUIDE\n감사합니다.\n메이트 드림.\n\n")

        // 요약표에서 생략한 전체 제목, 기관과 금액, 분류별 링크는 아래에서 모두 확인할 수 있다.
        val count = payload.cards.sumOf { card -> card.classifications.count { it.bidClsfcNo != null } }
        val summary = "공고 ${payload.cards.size}건 · 번호가 확인된 추천 분류 ${count}개"
        text.append(summary).append("\n\n")
        html.append("<h2 style=\"margin:48px 0 16px;font-size:16px\">$summary</h2>")
        payload.cards.forEach { card ->
            val noticeLink = "$listLink/${card.bidNoticeId}"
            val noticeNumber = payload.listings[card.bidNoticeId]?.noticeNumber
            val heading = if (noticeNumber == null) card.noticeName else "${card.noticeName} ($noticeNumber)"
            html.append("<article><h3 style=\"font-size:14px\"><a href=\"${escape(noticeLink)}\">${escape(heading)}</a></h3>")
            text.append("$heading\n공고 상세 보기: $noticeLink\n")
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
                    val link = "$noticeLink?bidClsfcNo=${URLEncoder.encode(number, StandardCharsets.UTF_8)}"
                    html.append(" <a href=\"").append(escape(link)).append("\">상세 보기</a>")
                    text.append(" ").append(link)
                }
                html.append("</li>")
                text.append('\n')
            }
            html.append("</ul></article>")
            text.append('\n')
        }
        return MatchedBidEmailBody(title, text.toString(), html.append("</div></body></html>").toString(), BANNER)
    }

    private fun header(
        title: String,
        total: String,
        nameLabel: String,
    ): String =
        """
        <!doctype html>
        <html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
        <body style="margin:0;background:#f8f9fa;color:#343a40;font:500 13px/18px Inter,Pretendard,sans-serif">
        <div style="margin:0 auto;max-width:652px;padding:24px;background:white;overflow-wrap:anywhere;word-break:break-word">
        <img src="cid:${BANNER.contentId}" width="652" alt="메이트" style="display:block;width:100%;height:auto;border-radius:8px">
        <h1 style="margin:24px 0 31px;font-size:24px;line-height:34px">$title</h1>
        <p style="margin:0;color:#868e96">오늘의 매칭 공고</p>
        <p style="margin:3px 0 32px;font-size:16px;line-height:22px;font-weight:700">$total</p>
        <table cellpadding="0" cellspacing="0" style="width:100%;table-layout:fixed;color:#495057;font-size:14px;line-height:20px">
        <thead><tr style="height:44px;color:#868e96;text-align:right">
        <th scope="col" aria-label="$nameLabel" style="width:49%"></th>
        <th scope="col" style="width:12.3%;box-sizing:border-box;font-weight:500;padding-right:8px">유형</th>
        <th scope="col" style="width:15.4%;box-sizing:border-box;font-weight:500;padding-right:8px">지역</th>
        <th scope="col" style="font-weight:500;padding-right:8px;padding-right:clamp(0px,10vw - 32px,8px)">마감</th>
        </tr></thead><tbody>
        """.trimIndent()

    private fun row(
        card: MatchedBidEmailCard,
        number: String,
        region: String,
        deadline: String,
        link: String,
    ): String =
        """
        <tr style="height:80px;text-align:right">
        <td style="text-align:left;padding:8px">
        <a href="${escape(link)}" style="display:block;color:#495057;text-decoration:none">
        <strong style="display:block;white-space:nowrap;text-overflow:ellipsis;overflow:hidden">${escape(card.noticeName)}</strong>
        <span style="display:block;margin-top:2px;font-size:12px;line-height:17px;color:#868e96">${escape(number)}</span></a>
        </td>
        <td style="padding-right:8px">${card.bidType.description}</td>
        <td style="padding-right:8px">${escape(region)}</td>
        <td style="padding-right:8px;padding-right:clamp(0px,10vw - 32px,8px)">$deadline</td>
        </tr>
        """.trimIndent()

    private fun footer(listLink: String): String =
        """
        </tbody></table>
        <div style="padding:50px 0 100px">
        <a href="${escape(listLink)}" style="display:inline-block;width:151px;text-align:center;padding:13px 0;
        background:#3182f6;border-radius:12px;
        color:white;font:600 16px/22px Pretendard,sans-serif;text-decoration:none">맞춤공고 확인하기</a>
        </div>
        <p style="margin:0">$GUIDE</p>
        <p style="margin:16px 0 0">감사합니다.<br>메이트 드림.</p>
        """.trimIndent()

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

    /** 단가계약 소수 기초금액은 반올림하지 않고 저장된 소수 자릿수(최대 넷째 자리)까지 자리 구분해 보인다. null은 미확인이다. */
    private fun money(value: BigDecimal?): String =
        value?.let {
            val format = NumberFormat.getNumberInstance(Locale.KOREA).apply { maximumFractionDigits = MAX_BASE_AMOUNT_FRACTION_DIGITS }
            "${format.format(it)}원"
        } ?: "미확인"

    companion object {
        private const val MAX_BASE_AMOUNT_FRACTION_DIGITS = 4
        private const val GUIDE = "이 메일은 메이트 자동조건(업종/지역/키워드 등)에 따라 생성되었습니다."
        private val BANNER = InlinePng("mate-bid-banner", ClassPathResource("mail/matched-bid-banner.png"))
        private val DELIVERY_DATE = DateTimeFormatter.ofPattern("yy년M월d일", Locale.KOREA)
        private val SHORT_TIME = DateTimeFormatter.ofPattern("yy-MM-dd HH:mm", Locale.KOREA).withZone(ZoneId.of("Asia/Seoul"))
        private val KST_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'KST'", Locale.KOREA).withZone(ZoneId.of("Asia/Seoul"))
    }
}

/** 같은 카드 전체를 표현한 대체 본문들이다. 자동 진단 문자열에 외부 내용을 포함하지 않는다. */
class MatchedBidEmailBody(
    val subject: String,
    val text: String,
    val html: String,
    val banner: InlinePng,
)
