package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentRejectCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentInclusionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReviewStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.dao.DataIntegrityViolationException
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeAValueComponentReviewServiceTest {
    private val reviewPort = mock(BidNoticeAValueComponentReviewPort::class.java)
    private val clock = Clock.fixed(Instant.parse("2026-07-25T01:30:00Z"), ZoneId.of("Asia/Seoul"))
    private val service = BidNoticeAValueComponentReviewService(reviewPort, clock)

    @DisplayName("검토 대상 조회는 허용된 limit을 저장소에 전달한다")
    @Test
    fun getReviewTargets_validLimit_returnsPortResults() {
        val expected = listOf(reviewResult())
        `when`(reviewPort.findReviewTargets(500)).thenReturn(expected)

        assertThat(service.getReviewTargets(500)).isSameAs(expected)
        verify(reviewPort).findReviewTargets(500)
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 501, 2147483647])
    @DisplayName("검토 대상 limit이 1~500 범위를 벗어나면 입력 오류로 거부한다")
    fun getReviewTargets_invalidLimit_rejects(limit: Int) {
        assertThatThrownBy { service.getReviewTargets(limit) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    @DisplayName("승인은 주입된 현재 시각과 command를 저장소에 전달한다")
    @Test
    fun approve_validCommand_delegatesWithClockTime() {
        val command = approveCommand()
        val expected = reviewResult(reviewStatus = BidNoticeAValueComponentReviewStatus.APPROVED)
        `when`(reviewPort.approve(command, CURRENT_AT)).thenReturn(expected)

        assertThat(service.approve(command)).isSameAs(expected)
        verify(reviewPort).approve(command, CURRENT_AT)
    }

    @DisplayName("승인 코드나 적용 기간 DB 충돌은 입력 오류로 변환한다")
    @Test
    fun approve_databaseConstraintConflict_mapsToInvalidInput() {
        val command = approveCommand()
        `when`(reviewPort.approve(command, CURRENT_AT))
            .thenThrow(DataIntegrityViolationException("overlap"))

        assertThatThrownBy { service.approve(command) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    @DisplayName("거절은 definition ID와 주입된 현재 시각을 저장소에 전달한다")
    @Test
    fun reject_validCommand_delegatesWithClockTime() {
        val command = BidNoticeAValueComponentRejectCommand(definitionId = 41L)
        val expected = reviewResult(reviewStatus = BidNoticeAValueComponentReviewStatus.REJECTED)
        `when`(reviewPort.reject(command.definitionId, CURRENT_AT)).thenReturn(expected)

        assertThat(service.reject(command)).isSameAs(expected)
        verify(reviewPort).reject(command.definitionId, CURRENT_AT)
    }

    private fun approveCommand(): BidNoticeAValueComponentApproveCommand =
        BidNoticeAValueComponentApproveCommand(
            definitionId = 41L,
            componentCode = "NEW_COST",
            componentName = "신규 비용",
            inclusionMode = BidNoticeAValueComponentInclusionMode.ALWAYS_WHEN_A_APPLIES,
            sourceFlagField = null,
            effectiveFrom = OffsetDateTime.parse("2026-07-01T00:00:00+09:00"),
            effectiveTo = null,
            officialSource = "공식 문서",
            officialVersion = "v1",
            approvedBy = "tester",
        )

    private fun reviewResult(
        reviewStatus: BidNoticeAValueComponentReviewStatus = BidNoticeAValueComponentReviewStatus.NEEDS_REVIEW,
    ): BidNoticeAValueComponentReviewResult =
        BidNoticeAValueComponentReviewResult(
            definitionId = 41L,
            componentCode = if (reviewStatus == BidNoticeAValueComponentReviewStatus.APPROVED) "NEW_COST" else null,
            sourceAmountField = "newCost",
            componentName = null,
            reviewStatus = reviewStatus,
            inclusionMode = null,
            sourceFlagField = null,
            effectiveFrom = null,
            effectiveTo = null,
            firstSeenAt = CURRENT_AT.minusDays(1),
            reprocessRequestId = null,
            duplicate = false,
        )

    private companion object {
        private val CURRENT_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
    }
}
