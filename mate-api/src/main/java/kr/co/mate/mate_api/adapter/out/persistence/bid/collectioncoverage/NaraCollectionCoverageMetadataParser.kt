package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePreparationPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageReason
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageResponseKind
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** DB 잠금 밖에서 원본 envelope·페이지 값·행 정체성을 추출한다. 정규화나 게시 성공을 판단하지 않는다. */
@Component
class NaraCollectionCoverageMetadataParser : NaraCollectionCoveragePreparationPort {
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    override fun prepare(command: BidNoticeListSourcePayloadIngestCommand): NaraCollectionCoveragePageMetadata? {
        if (command.collectionRunId == null) return null
        // 필드별 해석 전에 원문 준비 한도를 확인하고 수락할 응답 내용의 동일성을 계산한다.
        val fingerprint = NaraCollectionCoverageFingerprint().compute(command.payloadJson, command.requestParams)
        val request = command.requestParams
        val response = command.payloadJson.path("response")
        val body = response.path("body")
        val code = text(response.path("header").path("resultCode"))
        val explicitNoData = code == "03"
        val queryType = NaraBidNoticeQueryType.fromInqryDiv(text(request.path("inqryDiv")) ?: "") ?: NaraBidNoticeQueryType.BID_NOTICE_NO
        val rows = if (explicitNoData && empty(body.path("items"))) emptyList() else rows(body.path("items"))
        val identities =
            rows
                ?.mapNotNull { row ->
                    val number = text(row.path("bidNtceNo"))?.takeIf { it.isNotBlank() }
                    val order = text(row.path("bidNtceOrd"))?.takeIf { it.isNotBlank() }
                    if (number == null || order == null || number.length > 100 || order.length > 20) null else "$number:$order"
                }.orEmpty()
        val requestPage = positive(request.path("pageNo"))
        val requestSize = positive(request.path("numOfRows"))
        val responsePage = positive(body.path("pageNo"))
        val responseSize = positive(body.path("numOfRows"))
        val total = if (explicitNoData && absent(body.path("totalCount"))) 0L else nonNegative(body.path("totalCount"))
        val start = minute(request.path("inqryBgnDt"))
        val end = minute(request.path("inqryEndDt"))?.plusSeconds(60)
        val reason =
            when {
                !response.isObject ||
                    (
                        !body.isObject &&
                            !(
                                explicitNoData &&
                                    empty(
                                        body,
                                    )
                            )
                    ) -> NaraCollectionCoverageReason.MALFORMED_METADATA
                code !in setOf("00", "03") -> NaraCollectionCoverageReason.SOURCE_ERROR
                explicitNoData && (total != 0L || rows == null || rows.isNotEmpty() || requestPage != 1) ->
                    NaraCollectionCoverageReason.RESPONSE_MISMATCH
                explicitNoData &&
                    (
                        (
                            !absent(
                                body.path("pageNo"),
                            ) &&
                                responsePage == null
                        ) ||
                            (
                                !absent(
                                    body.path("numOfRows"),
                                ) &&
                                    responseSize == null
                            )
                    ) -> NaraCollectionCoverageReason.MALFORMED_METADATA
                rows == null ||
                    rows.size != identities.size ||
                    requestPage == null ||
                    requestSize == null ||
                    (!explicitNoData && (responsePage == null || responseSize == null)) ||
                    total == null ||
                    start == null ||
                    end == null -> NaraCollectionCoverageReason.MALFORMED_METADATA
                else -> null
            }
        return NaraCollectionCoveragePageMetadata(
            NaraCollectionCoverageGroup(command.operation, queryType),
            requestPage ?: 0,
            requestSize,
            start,
            end,
            responsePage,
            responseSize,
            total,
            identities,
            fingerprint,
            reason,
            if (explicitNoData) NaraCollectionCoverageResponseKind.EXPLICIT_NO_DATA else NaraCollectionCoverageResponseKind.PAGE,
        )
    }

    /** items 배열, 단일 item, 명시적인 빈 items만 받아 누락된 envelope를 0건으로 오인하지 않는다. */
    private fun rows(node: JsonNode): List<JsonNode>? =
        when {
            node.isArray -> if (node.size() <= 1_000) node.toList() else null
            node.isString && node.stringValue().isEmpty() -> emptyList()
            node.isObject ->
                node.path("item").let { item ->
                    when {
                        item.isArray -> if (item.size() <= 1_000) item.toList() else null
                        item.isObject -> listOf(item)
                        item.isString && item.stringValue().isEmpty() -> emptyList()
                        else -> null
                    }
                }
            else -> null
        }

    /** 명시적인 원천 03을 처리할 때만 생략·null·빈 표현을 0건 선언의 일부로 인정한다. */
    private fun empty(node: JsonNode): Boolean =
        node.isMissingNode ||
            node.isNull ||
            (node.isString && node.stringValue().isEmpty()) ||
            ((node.isObject || node.isArray) && node.size() == 0)

    /** 생략된 숫자만 03 의미에서 보완하며 잘못된 문자열·배열은 실제 숫자로 바꾸지 않는다. */
    private fun absent(node: JsonNode): Boolean = node.isMissingNode || node.isNull

    /** 문자열과 JSON 정수만 허용해 소수·지수·범위 초과를 추정 변환하지 않는다. */
    private fun text(node: JsonNode): String? =
        when {
            node.isString -> node.stringValue()
            node.isIntegralNumber -> node.toString()
            else -> null
        }

    /** 원천 건수는 음수·선행 0·32비트 범위 초과를 추정 보정하지 않으며 잘못된 값은 null이다. */
    private fun nonNegative(node: JsonNode): Long? =
        text(node)?.takeIf { it.matches(Regex("0|[1-9][0-9]{0,9}")) }?.toLongOrNull()?.takeIf {
            it <=
                Int.MAX_VALUE
        }

    /** 페이지 번호와 크기는 1 이상이어야 하며 생략되거나 유효하지 않은 값은 null이다. */
    private fun positive(node: JsonNode): Int? = nonNegative(node)?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()

    /** 나라장터 분 단위 시각은 서울 시간으로 읽고 UTC instant로 비교한다. */
    private fun minute(node: JsonNode): Instant? =
        try {
            text(node)?.takeIf { it.length == 12 }?.let { LocalDateTime.parse(it, MINUTE_FORMAT).atZone(SEOUL).toInstant() }
        } catch (_: DateTimeParseException) {
            null
        }

    private companion object {
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        private val MINUTE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuuMMddHHmm").withResolverStyle(ResolverStyle.STRICT)
    }
}
