package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class NaraBidNoticeReannouncementMetadataNormalizerTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    fun `official Y marks a registration notice as reannouncement`() {
        assertThat(normalize(reannouncementYn = "Y", noticeKindName = "등록공고").isReannouncement).isTrue()
    }

    @Test
    fun `official N overrides the legacy reannouncement notice kind`() {
        assertThat(normalize(reannouncementYn = "N", noticeKindName = "재공고").isReannouncement).isFalse()
    }

    @Test
    fun `legacy notice kind is used when the official flag is absent`() {
        assertThat(normalize(reannouncementYn = null, noticeKindName = "재공고").isReannouncement).isTrue()
    }

    @Test
    fun `previous notice number is trimmed and blank is treated as absent`() {
        assertThat(normalize(reannouncementYn = "Y", previousBidNoticeNo = " 2026000001 ").previousBidNoticeNo)
            .isEqualTo("2026000001")
        assertThat(normalize(reannouncementYn = "Y", previousBidNoticeNo = "   ").previousBidNoticeNo).isNull()
    }

    @Test
    fun `invalid string values return their field-specific errors`() {
        assertFailure(
            normalizeRaw(text("YES"), text(null)),
            NaraBidNoticeListParseErrorCode.INVALID_REANNOUNCEMENT_FLAG,
            "reNtceYn",
        )
        assertFailure(
            normalizeRaw(text(null), text("2026 000001")),
            NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO,
            "befBidBbancNo",
        )
        assertFailure(
            normalizeRaw(text("N"), text("2026000001")),
            NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO,
            "befBidBbancNo",
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["true", "1", "{}", "[]"])
    fun `non-string official flag values return a flag type error`(value: String) {
        assertFailure(
            normalizeRaw(json(value), text(null)),
            NaraBidNoticeListParseErrorCode.INVALID_REANNOUNCEMENT_FLAG,
            "reNtceYn",
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["true", "1", "{}", "[]"])
    fun `non-string previous notice values return an identifier type error`(value: String) {
        assertFailure(
            normalizeRaw(text(null), json(value)),
            NaraBidNoticeListParseErrorCode.INVALID_PREVIOUS_BID_NOTICE_NO,
            "befBidBbancNo",
        )
    }

    private fun normalize(
        reannouncementYn: String? = null,
        noticeKindName: String? = "등록공고",
        previousBidNoticeNo: String? = null,
    ): NaraBidNoticeReannouncementMetadataNormalizer.Result.Success =
        normalizeRaw(text(reannouncementYn), text(previousBidNoticeNo), noticeKindName)
            as NaraBidNoticeReannouncementMetadataNormalizer.Result.Success

    private fun normalizeRaw(
        reannouncementYn: JsonNode,
        previousBidNoticeNo: JsonNode,
        noticeKindName: String? = "등록공고",
    ): NaraBidNoticeReannouncementMetadataNormalizer.Result =
        NaraBidNoticeReannouncementMetadataNormalizer.normalize(
            reannouncementYn,
            noticeKindName,
            previousBidNoticeNo,
        )

    private fun assertFailure(
        result: NaraBidNoticeReannouncementMetadataNormalizer.Result,
        errorCode: NaraBidNoticeListParseErrorCode,
        errorField: String,
    ) {
        assertThat(result).isInstanceOf(NaraBidNoticeReannouncementMetadataNormalizer.Result.Failure::class.java)
        result as NaraBidNoticeReannouncementMetadataNormalizer.Result.Failure
        assertThat(result.errorCode).isEqualTo(errorCode)
        assertThat(result.errorField).isEqualTo(errorField)
    }

    private fun text(value: String?): JsonNode = value?.let(jsonMapper.nodeFactory::textNode) ?: jsonMapper.nodeFactory.nullNode()

    private fun json(value: String): JsonNode = jsonMapper.readTree(value)
}
