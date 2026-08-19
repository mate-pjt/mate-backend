package kr.co.mate.mate_api.application.service.bid.purchaseitem

import kr.co.mate.mate_api.application.port.input.bid.purchaseitem.BidNoticePurchaseItemSpecificationType

/** 원문 specification을 변경하지 않고 inline 값과 문서 참조 여부를 판정한다. */
internal object BidNoticePurchaseItemSpecificationPolicy {
    /** 문서 종류와 참조 표현이 모두 있을 때만 문서 참조로 분류한다. */
    fun classify(specification: String?): BidNoticePurchaseItemSpecificationType {
        if (specification.isNullOrBlank()) return BidNoticePurchaseItemSpecificationType.SOURCE_NOT_PROVIDED
        val normalized = WHITESPACE.replace(specification.lowercase(), "")
        val hasDocumentType = DOCUMENT_TYPES.any(normalized::contains)
        val hasReferenceExpression = REFERENCE_EXPRESSIONS.any(normalized::contains)
        return if (hasDocumentType && hasReferenceExpression) {
            BidNoticePurchaseItemSpecificationType.DOCUMENT_REFERENCE
        } else {
            BidNoticePurchaseItemSpecificationType.INLINE_TEXT
        }
    }

    private val WHITESPACE = Regex("\\s+")
    private val DOCUMENT_TYPES = listOf("규격서", "사양서", "제안요청서")
    private val REFERENCE_EXPRESSIONS = listOf("참조", "첨부", "별첨", "확인")
}
