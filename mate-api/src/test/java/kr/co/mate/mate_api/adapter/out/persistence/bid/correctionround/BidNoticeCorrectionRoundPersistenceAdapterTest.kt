package kr.co.mate.mate_api.adapter.out.persistence.bid.correctionround

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQuery
import kr.co.mate.mate_api.application.port.input.bid.correctionround.BidNoticeCorrectionRoundQueryUseCase
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeCorrectionRoundPersistenceAdapterTest {
    @Autowired
    private lateinit var useCase: BidNoticeCorrectionRoundQueryUseCase

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    @DisplayName("같은 원본 공고번호의 공개 차수만 현재 차수를 포함해 최신 차수부터 앞자리 0을 보존해 반환한다")
    fun get_returnsPublicRoundsOfSameNoticeNoNewestFirst() {
        val first = insertNotice(NOTICE_NO, "000", publishedAt = NOW.minusDays(3))
        val second = insertNotice(NOTICE_NO, "001", changedAt = NOW.minusDays(2), changeReason = "개찰일시 변경")
        val third = insertNotice(NOTICE_NO, "010", changedAt = NOW.minusDays(1), changeReason = "참가자격 변경")
        insertNotice(NOTICE_NO, "002", userPublished = false)
        insertNotice(NOTICE_NO, "003", deletedAt = NOW, userPublished = true)
        insertNotice("R26BK99999999", "011")

        val result = useCase.get(BidNoticeCorrectionRoundQuery(second))

        assertThat(result.items.map { it.bidNoticeId }).containsExactly(third, second, first)
        assertThat(result.items.map { it.bidNtceOrd }).containsExactly("010", "001", "000")
        assertThat(result.items.map { it.bidNtceNo }).containsOnly(NOTICE_NO)
        assertThat(result.items.map { it.current }).containsExactly(false, true, false)
        val current = result.items[1]
        assertThat(current.changeReason).isEqualTo("개찰일시 변경")
        assertThat(current.noticeChangedAt).isEqualTo(LocalDateTime.parse("2026-08-22T10:00:00"))
        assertThat(result.items[2].noticeChangedAt).isNull()
        assertThat(result.items[2].noticePublishedAt).isEqualTo(LocalDateTime.parse("2026-08-21T10:00:00"))
    }

    @Test
    @DisplayName("차수가 하나뿐인 공고는 현재 차수 한 건의 목록을 반환한다")
    fun get_singleRound_returnsCurrentOnly() {
        val only = insertNotice(NOTICE_NO, "000")

        val result = useCase.get(BidNoticeCorrectionRoundQuery(only))

        assertThat(result.items).singleElement().satisfies({ assertThat(it.current).isTrue() })
    }

    @Test
    @DisplayName("기준 공고가 미공개·삭제·미존재이면 공고 상세와 같은 공고 없음 오류를 낸다")
    fun get_unpublishedDeletedOrMissingBase_throwsNotFound() {
        val unpublished = insertNotice(NOTICE_NO, "000", userPublished = false)
        val deleted = insertNotice(NOTICE_NO, "001", deletedAt = NOW, userPublished = true)
        insertNotice(NOTICE_NO, "002")

        listOf(unpublished, deleted, Long.MAX_VALUE).forEach { bidNoticeId ->
            assertThatThrownBy { useCase.get(BidNoticeCorrectionRoundQuery(bidNoticeId)) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
                }
        }
    }

    private fun insertNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
        changedAt: OffsetDateTime? = null,
        changeReason: String? = null,
        publishedAt: OffsetDateTime? = null,
        deletedAt: OffsetDateTime? = null,
        userPublished: Boolean = deletedAt == null,
    ): Long {
        val bidNoticeId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO bid_notices (
                        bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status,
                        notice_changed_at, change_reason, notice_published_at, deleted_at
                    ) VALUES (?, ?, ?, 'CONSTRUCTION', 'NORMAL', ?, ?, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    bidNtceNo,
                    bidNtceOrd,
                    "$bidNtceNo-$bidNtceOrd 공고",
                    changedAt,
                    changeReason,
                    publishedAt,
                    deletedAt,
                ),
            )
        if (userPublished) {
            jdbc.update(
                "INSERT INTO bid_notice_user_publications (bid_notice_id, published_at) VALUES (?, ?)",
                bidNoticeId,
                NOW,
            )
        }
        return bidNoticeId
    }

    private companion object {
        const val NOTICE_NO = "R26BK00000285"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-24T10:00:00+09:00")
    }
}
