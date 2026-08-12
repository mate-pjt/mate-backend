package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailCandidate
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BidNoticeResultDetailTargetSelectionPolicyTest {
    private val policy = BidNoticeResultDetailTargetSelectionPolicy()

    @Test
    @DisplayName("OPENED 결과는 참여업체·최종낙찰·복수예비가격 target을 선택한다")
    fun select_openedResult_createsParticipantAwardAndReserveTargets() {
        val targets = policy.select(10, listOf(candidate(status = "OPENED")))

        assertThat(targets.map { it.sourceOperation }).containsExactlyInAnyOrder(
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
            BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL,
        )
        assertThat(targets.single { it.sourceOperation.semanticGroup == BidNoticeResultSemanticGroup.PARTICIPANT }.bidResultId)
            .isEqualTo(100)
        assertThat(targets.single { it.sourceOperation.semanticGroup == BidNoticeResultSemanticGroup.FINAL_AWARD }.targetResultIds)
            .containsExactly(100)
    }

    @Test
    @DisplayName("UNSUCCESSFUL 결과는 유찰·재입찰 상세를 선택하고 최종낙찰 조회는 생략한다")
    fun select_unsuccessfulResult_createsFailureAndRebidWithoutAward() {
        val targets = policy.select(10, listOf(candidate(status = "UNSUCCESSFUL")))

        assertThat(targets.map { it.sourceOperation.semanticGroup })
            .contains(
                BidNoticeResultSemanticGroup.PARTICIPANT,
                BidNoticeResultSemanticGroup.FAILING,
                BidNoticeResultSemanticGroup.REBID,
                BidNoticeResultSemanticGroup.RESERVE_PRICE,
            ).doesNotContain(BidNoticeResultSemanticGroup.FINAL_AWARD)
    }

    @Test
    @DisplayName("HAS_ROWS 또는 NO_ROWS로 정상 관측된 result-level source는 다시 선택하지 않는다")
    fun select_normallyObservedResultSources_skipsThoseTargets() {
        val states =
            mapOf(
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT to "NO_ROWS",
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING to "HAS_ROWS",
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID to "HAS_ROWS",
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL to "HAS_ROWS",
            )

        val targets = policy.select(10, listOf(candidate(status = "UNSUCCESSFUL", states = states)))

        assertThat(targets).isEmpty()
    }

    @Test
    @DisplayName("같은 공고의 여러 결과는 notice-level target 하나와 정렬된 result snapshot으로 합친다")
    fun select_multipleResultsOfSameNotice_createsSingleNoticeTargetsWithSortedResultIds() {
        val targets = policy.select(10, listOf(candidate(id = 102), candidate(id = 101)))

        val noticeTargets = targets.filter { it.bidResultId == null }
        assertThat(noticeTargets).hasSize(2)
        assertThat(noticeTargets).allSatisfy { assertThat(it.targetResultIds).containsExactly(101, 102) }
    }

    @Test
    @DisplayName("같은 공고 discovery의 businessType이 다르면 C006이다")
    fun select_sameNoticeWithDifferentBusinessTypes_throwsInternalServerError() {
        val exception =
            assertThrows<MateException> {
                policy.select(10, listOf(candidate(type = BidType.CONSTRUCTION), candidate(id = 101, type = BidType.GOODS)))
            }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun candidate(
        id: Long = 100,
        status: String = "OPENED",
        type: BidType = BidType.CONSTRUCTION,
        states: Map<BidNoticeResultSourceOperation, String> = emptyMap(),
    ) = BidNoticeResultDetailCandidate(
        id,
        5,
        "R26BK00000001",
        "000",
        type,
        status,
        states,
    )
}
