package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.time.OffsetDateTime

class NaraBidNoticeChangeMetadataNormalizerTest {
    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("officialNoticeKinds")
    @DisplayName("공식 공고 종류 네 가지를 정확한 상태로 변환한다")
    fun normalize_officialNoticeKind_mapsExactStatus(
        noticeKindName: String,
        expectedStatus: BidNoticeStatus,
    ) {
        val result = normalize(noticeKindName = noticeKindName)

        assertThat(result).isInstanceOf(NaraBidNoticeChangeMetadataNormalizer.Result.Success::class.java)
        assertThat((result as NaraBidNoticeChangeMetadataNormalizer.Result.Success).status).isEqualTo(expectedStatus)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changedNoticeKinds")
    @DisplayName("변경·취소 공고는 검증된 변경 시각과 원문 사유를 보존한다")
    fun normalize_changedNotice_preservesChangedAtAndRawReason(
        noticeKindName: String,
        expectedStatus: BidNoticeStatus,
    ) {
        val result =
            normalize(
                noticeKindName = noticeKindName,
                changedAtText = "2026-08-11 14:30:00",
                changeReasonText = "  공동수급협정서 접수 여부 변경  ",
            ) as NaraBidNoticeChangeMetadataNormalizer.Result.Success

        assertThat(result.status).isEqualTo(expectedStatus)
        assertThat(result.noticeChangedAt).isEqualTo(SOURCE_VERSION_AT)
        assertThat(result.changeReason).isEqualTo("  공동수급협정서 접수 여부 변경  ")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unchangedNoticeKinds")
    @DisplayName("등록·재공고는 원문에 정정 값이 있어도 사용자 정정 정보를 남기지 않는다")
    fun normalize_unchangedNotice_discardsChangeMetadata(
        noticeKindName: String,
        expectedStatus: BidNoticeStatus,
    ) {
        val result =
            normalize(
                noticeKindName = noticeKindName,
                changedAtText = "2026-08-11 14:30:00",
                changeReasonText = "정정 사유",
            ) as NaraBidNoticeChangeMetadataNormalizer.Result.Success

        assertThat(result.status).isEqualTo(expectedStatus)
        assertThat(result.noticeChangedAt).isNull()
        assertThat(result.changeReason).isNull()
    }

    @ParameterizedTest(name = "changedAt={0}, reason={1}")
    @MethodSource("absentChangeMetadata")
    @DisplayName("변경공고의 누락·빈·공백 정정 값은 null로 정규화한다")
    fun normalize_modifiedNoticeAbsentMetadata_returnsNulls(
        changedAtText: String?,
        changeReasonText: String?,
    ) {
        val result =
            normalize(
                noticeKindName = "변경공고",
                changedAtText = changedAtText,
                changeReasonText = changeReasonText,
            ) as NaraBidNoticeChangeMetadataNormalizer.Result.Success

        assertThat(result.noticeChangedAt).isNull()
        assertThat(result.changeReason).isNull()
    }

    @ParameterizedTest(name = "invalid kind={0}")
    @MethodSource("invalidNoticeKinds")
    @DisplayName("누락·공백·임의 공고 종류를 INVALID_NOTICE_KIND로 거부한다")
    fun normalize_invalidNoticeKind_returnsFailure(noticeKindName: String?) {
        val result = normalize(noticeKindName = noticeKindName)

        assertThat(result).isInstanceOf(NaraBidNoticeChangeMetadataNormalizer.Result.Failure::class.java)
        val failure = result as NaraBidNoticeChangeMetadataNormalizer.Result.Failure
        assertThat(failure.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_NOTICE_KIND)
        assertThat(failure.errorField).isEqualTo("ntceKindNm")
    }

    @Test
    @DisplayName("정정 사유는 supplementary Unicode를 code point 기준 4000자까지 허용한다")
    fun normalize_changeReasonAtCodePointLimit_preservesValue() {
        val reason = "😀".repeat(4_000)

        val result =
            normalize(noticeKindName = "취소공고", changeReasonText = reason)
                as NaraBidNoticeChangeMetadataNormalizer.Result.Success

        assertThat(result.changeReason).isEqualTo(reason)
    }

    @Test
    @DisplayName("정정 사유가 4000 code point를 초과하면 INVALID_CHANGE_REASON으로 거부한다")
    fun normalize_changeReasonOverCodePointLimit_returnsFailure() {
        val result = normalize(noticeKindName = "변경공고", changeReasonText = "😀".repeat(4_001))

        assertThat(result).isInstanceOf(NaraBidNoticeChangeMetadataNormalizer.Result.Failure::class.java)
        val failure = result as NaraBidNoticeChangeMetadataNormalizer.Result.Failure
        assertThat(failure.errorCode).isEqualTo(NaraBidNoticeListParseErrorCode.INVALID_CHANGE_REASON)
        assertThat(failure.errorField).isEqualTo("chgNtceRsn")
    }

    private fun normalize(
        noticeKindName: String?,
        changedAtText: String? = null,
        changeReasonText: String? = null,
    ): NaraBidNoticeChangeMetadataNormalizer.Result =
        NaraBidNoticeChangeMetadataNormalizer.normalize(
            noticeKindName = noticeKindName,
            changedAtText = changedAtText,
            changeReasonText = changeReasonText,
            sourceVersionAt = SOURCE_VERSION_AT,
        )

    companion object {
        private val SOURCE_VERSION_AT = OffsetDateTime.parse("2026-08-11T14:30:00+09:00")

        @JvmStatic
        fun officialNoticeKinds(): List<Arguments> =
            listOf(
                Arguments.of("등록공고", BidNoticeStatus.NORMAL),
                Arguments.of("변경공고", BidNoticeStatus.MODIFIED),
                Arguments.of("취소공고", BidNoticeStatus.CANCELLED),
                Arguments.of("재공고", BidNoticeStatus.REBID),
            )

        @JvmStatic
        fun changedNoticeKinds(): List<Arguments> =
            listOf(
                Arguments.of("변경공고", BidNoticeStatus.MODIFIED),
                Arguments.of("취소공고", BidNoticeStatus.CANCELLED),
            )

        @JvmStatic
        fun unchangedNoticeKinds(): List<Arguments> =
            listOf(
                Arguments.of("등록공고", BidNoticeStatus.NORMAL),
                Arguments.of("재공고", BidNoticeStatus.REBID),
            )

        @JvmStatic
        fun absentChangeMetadata(): List<Arguments> =
            listOf(
                Arguments.of(null, null),
                Arguments.of("", ""),
                Arguments.of("   ", "   "),
            )

        @JvmStatic
        fun invalidNoticeKinds(): List<Arguments> =
            listOf(
                Arguments.of(null as String?),
                Arguments.of(""),
                Arguments.of("   "),
                Arguments.of("normal"),
                Arguments.of("변경 공고"),
            )
    }
}
