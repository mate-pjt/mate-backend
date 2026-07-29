package kr.co.mate.mate_api.application.service.bid

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource
import java.time.OffsetDateTime

class NaraBidNoticeSourceVersionTest {
    @DisplayName("chgDt가 유효하면 더 늦은 rgstDt가 있어도 chgDt를 원본 버전으로 사용한다")
    @Test
    fun select_validChangedAt_prefersChangedAt() {
        val result =
            selectNaraBidNoticeSourceVersion(
                chgDt = "2026-07-01 10:00:00",
                rgstDt = "2026-07-02 10:00:00",
            )

        assertThat(result)
            .isEqualTo(
                NaraBidNoticeSourceVersionResult.Success(
                    OffsetDateTime.parse("2026-07-01T10:00:00+09:00"),
                ),
            )
    }

    @DisplayName("chgDt가 없거나 비어 있으면 rgstDt를 원본 버전으로 사용한다")
    @ParameterizedTest(name = "chgDt={0}")
    @NullAndEmptySource
    @ValueSource(strings = [" ", "   "])
    fun select_blankChangedAt_fallsBackToRegisteredAt(chgDt: String?) {
        val result =
            selectNaraBidNoticeSourceVersion(
                chgDt = chgDt,
                rgstDt = "2026-07-01 09:00:00",
            )

        assertThat(result)
            .isEqualTo(
                NaraBidNoticeSourceVersionResult.Success(
                    OffsetDateTime.parse("2026-07-01T09:00:00+09:00"),
                ),
            )
    }

    @DisplayName("chgDt가 존재하지만 형식이 잘못되면 유효한 rgstDt로 대체하지 않는다")
    @ParameterizedTest
    @ValueSource(
        strings = [
            "2026-07-01T10:00:00",
            "2026-02-29 10:00:00",
            "2026-07-01 24:00:00",
        ],
    )
    fun select_invalidChangedAt_returnsChangedAtFailure(chgDt: String) {
        val result =
            selectNaraBidNoticeSourceVersion(
                chgDt = chgDt,
                rgstDt = "2026-07-01 09:00:00",
            )

        assertThat(result).isInstanceOf(NaraBidNoticeSourceVersionResult.Failure::class.java)
        assertThat((result as NaraBidNoticeSourceVersionResult.Failure).field).isEqualTo("chgDt")
    }

    @DisplayName("사용할 수 있는 원본 버전 시각이 없으면 rgstDt 실패로 반환한다")
    @ParameterizedTest
    @ValueSource(strings = ["", "invalid", "2026-02-29 10:00:00"])
    fun select_noValidSourceVersion_returnsRegisteredAtFailure(rgstDt: String) {
        val result =
            selectNaraBidNoticeSourceVersion(
                chgDt = null,
                rgstDt = rgstDt,
            )

        assertThat(result).isInstanceOf(NaraBidNoticeSourceVersionResult.Failure::class.java)
        assertThat((result as NaraBidNoticeSourceVersionResult.Failure).field).isEqualTo("rgstDt")
    }
}
