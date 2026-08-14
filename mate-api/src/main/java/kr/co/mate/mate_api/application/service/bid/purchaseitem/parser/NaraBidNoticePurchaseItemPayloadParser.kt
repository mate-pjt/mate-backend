package kr.co.mate.mate_api.application.service.bid.purchaseitem.parser

import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemFailure
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemStagingRow
import kr.co.mate.mate_api.application.port.out.bid.purchaseitem.PurchaseItemTargetRecord
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.math.BigDecimal

/** 나라장터 구매대상 품목 한 페이지를 target별 staging 행과 item 실패로 해석한다. */
@Component
class NaraBidNoticePurchaseItemPayloadParser {
    fun parse(
        payload: JsonNode,
        businessType: BidType,
        queryType: NaraBidNoticeQueryType,
        targets: List<PurchaseItemTargetRecord>,
        directTargetId: Long?,
    ): PurchaseItemParseResult {
        val itemsNode = payload.path("response").path("body").path("items")
        val itemNode = itemsNode.path("item")
        val items =
            when {
                itemNode.isArray -> itemNode.toList()
                itemNode.isObject -> listOf(itemNode)
                itemsNode.isArray -> itemsNode.toList()
                itemNode.isMissingNode || itemNode.isNull -> emptyList()
                else -> throw PurchaseItemEnvelopeException("구매품목 items.item이 배열 또는 객체가 아닙니다.")
            }
        val targetByKey = targets.associateBy { it.bidNtceNo.trim() to it.bidNtceOrd.trim() }
        val directTarget = directTargetId?.let { id -> targets.singleOrNull { it.id == id } }
        if (directTargetId != null && directTarget == null) throw PurchaseItemEnvelopeException("단건 원문의 target을 찾을 수 없습니다.")
        val rows = mutableListOf<PurchaseItemStagingRow>()
        val failures = mutableListOf<PurchaseItemFailure>()
        var excluded = 0
        items.forEachIndexed { index, item ->
            val no = item.text("bidNtceNo")
            val ord = item.text("bidNtceOrd")
            val target =
                if (queryType ==
                    NaraBidNoticeQueryType.BID_NOTICE_NO
                ) {
                    directTarget
                } else {
                    no?.let { n -> ord?.let { o -> targetByKey[n.trim() to o.trim()] } }
                }
            if (target == null) {
                excluded++
                return@forEachIndexed
            }
            if (queryType == NaraBidNoticeQueryType.BID_NOTICE_NO &&
                (no?.trim() != target.bidNtceNo.trim() || ord?.trim() != target.bidNtceOrd.trim())
            ) {
                failures +=
                    failure(
                        index,
                        target.id,
                        "PURCHASE_ITEM_TARGET_MISMATCH",
                        "bidNtceNo",
                        "단건 원문 row의 공고번호 또는 차수가 target과 일치하지 않습니다.",
                        item,
                    )
                return@forEachIndexed
            }
            val rowBusiness = item.text("bsnsDivNm")
            if (rowBusiness != null && !matchesBusiness(rowBusiness, businessType)) {
                failures +=
                    failure(
                        index,
                        target.id,
                        "PURCHASE_ITEM_BUSINESS_MISMATCH",
                        "bsnsDivNm",
                        "구매품목 row의 업무 유형이 source operation과 일치하지 않습니다.",
                        item,
                    )
                return@forEachIndexed
            }
            val bidClsfcNo = item.text("bidClsfcNo")?.takeIf { it.isNotBlank() }
            val sequence = item.int("prdctSno")
            if (bidClsfcNo == null || sequence == null || sequence <= 0) {
                failures +=
                    failure(
                        index,
                        target.id,
                        "PURCHASE_ITEM_SOURCE_KEY_INVALID",
                        if (bidClsfcNo == null) "bidClsfcNo" else "prdctSno",
                        "구매품목 source key가 없거나 올바르지 않습니다.",
                        item,
                    )
                return@forEachIndexed
            }
            try {
                rows +=
                    PurchaseItemStagingRow(
                        target.id,
                        index,
                        bidClsfcNo,
                        sequence,
                        item.textAny("prdctClsfcNo", "itemClsfcNo"),
                        item.textAny("prdctClsfcNoNm", "itemClsfcNm"),
                        item.textAny("dtilPrdctClsfcNo", "dtilItemNo"),
                        item.textAny("dtilPrdctClsfcNoNm", "dtilItemNm"),
                        item.textAny("prdctSpecNm", "specification"),
                        item.decimalAny("qty", "quantity"),
                        item.textAny("unit", "unitNm"),
                        item.decimalAny("uprc", "unitPrice", "unitPrc"),
                        item.textAny("dlvrTmlmtDt", "deliveryDeadline"),
                        item.intAny("dlvrDaynum", "deliveryDays"),
                        item.textAny("dlvrPlce", "deliveryPlace"),
                        item.textAny("dlvryCndtnNm", "dlvrCndtn", "deliveryCondition"),
                    )
            } catch (exception: IllegalArgumentException) {
                failures +=
                    failure(
                        index,
                        target.id,
                        "PURCHASE_ITEM_VALUE_INVALID",
                        null,
                        exception.message ?: "구매품목 값이 올바르지 않습니다.",
                        item,
                    )
            }
        }
        return PurchaseItemParseResult(items.size, rows, failures, excluded)
    }

    private fun matchesBusiness(
        value: String,
        type: BidType,
    ): Boolean =
        when (type) {
            BidType.GOODS -> value.contains("물품") || value.equals("GOODS", true)
            BidType.SERVICE -> value.contains("용역") || value.equals("SERVICE", true)
            BidType.CONSTRUCTION -> false
        }

    private fun failure(
        index: Int,
        targetId: Long?,
        code: String,
        field: String?,
        message: String,
        raw: JsonNode,
    ) = PurchaseItemFailure(index, targetId, code, field, message, raw)

    private fun JsonNode.text(name: String): String? =
        path(name)
            .takeUnless {
                it.isMissingNode || it.isNull
            }?.asText()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun JsonNode.textAny(vararg names: String): String? = names.firstNotNullOfOrNull { text(it) }

    private fun JsonNode.int(name: String): Int? = text(name)?.toIntOrNull()

    private fun JsonNode.intAny(vararg names: String): Int? = names.firstNotNullOfOrNull { int(it) }

    private fun JsonNode.decimalAny(vararg names: String): BigDecimal? =
        names.firstNotNullOfOrNull { name ->
            text(name)?.let { value -> value.replace(",", "").toBigDecimalOrNull() ?: throw IllegalArgumentException("$name 값이 숫자가 아닙니다.") }
        }
}

data class PurchaseItemParseResult(
    val itemCount: Int,
    val rows: List<PurchaseItemStagingRow>,
    val failures: List<PurchaseItemFailure>,
    val excludedCount: Int,
)

class PurchaseItemEnvelopeException(
    message: String,
) : RuntimeException(message)
