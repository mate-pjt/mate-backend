package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class BidNoticeUpsertCommandConsolidatorTest {
    @DisplayName("같은 공고의 여러 버전은 입력 순서와 관계없이 가장 최신 command 하나로 정리한다")
    @Test
    fun consolidate_sameKeyDifferentVersions_selectsLatestRegardlessOfOrder() {
        val older = command(version = "2026-07-01T09:00:00+09:00", noticeName = "과거")
        val newer = command(version = "2026-07-01T10:00:00+09:00", noticeName = "최신")

        assertThat(listOf(older, newer).consolidateBySourceVersion()).containsExactly(newer)
        assertThat(listOf(newer, older).consolidateBySourceVersion()).containsExactly(newer)
    }

    @DisplayName("같은 공고·버전·내용이 반복되면 정상적으로 하나로 정리한다")
    @Test
    fun consolidate_identicalCommands_collapsesDuplicates() {
        val command = command()

        assertThat(listOf(command, command.copy()).consolidateBySourceVersion()).containsExactly(command)
    }

    @DisplayName("같은 공고·최신 버전에 서로 다른 내용이 있으면 배열 순서로 임의 선택하지 않는다")
    @Test
    fun consolidate_sameLatestVersionDifferentContents_rejectsConflict() {
        val first = command(noticeName = "첫 번째")
        val second = command(noticeName = "두 번째")

        assertThatThrownBy {
            listOf(first, second).consolidateBySourceVersion()
        }.isInstanceOf(BidNoticeSourceVersionConflictException::class.java)
    }

    @DisplayName("같은 공고·버전의 신규 공식 메타데이터가 다르면 원천 충돌로 거부한다")
    @Test
    fun consolidate_sameLatestVersionDifferentOfficialMetadata_rejectsConflict() {
        val first = command(referenceNumber = "REF-1")
        val second = command(referenceNumber = "REF-2")

        assertThatThrownBy {
            listOf(first, second).consolidateBySourceVersion()
        }.isInstanceOf(BidNoticeSourceVersionConflictException::class.java)
    }

    @DisplayName("공고차수가 다르면 같은 공고번호여도 별도 command로 유지한다")
    @Test
    fun consolidate_differentOrders_keepsSeparateCommands() {
        val first = command(bidNtceOrd = "00")
        val second = command(bidNtceOrd = "01")

        assertThat(listOf(second, first).consolidateBySourceVersion()).containsExactly(first, second)
    }

    private fun command(
        bidNtceOrd: String = "00",
        version: String = "2026-07-01T10:00:00+09:00",
        noticeName: String = "공고",
        referenceNumber: String? = null,
    ): BidNoticeUpsertCommand =
        BidNoticeUpsertCommand(
            bidNtceNo = "2026000001",
            bidNtceOrd = bidNtceOrd,
            sourceVersionAt = OffsetDateTime.parse(version),
            noticeName = noticeName,
            procedureMetadata = BidNoticeProcedureMetadata(referenceNumber = referenceNumber),
        )
}
