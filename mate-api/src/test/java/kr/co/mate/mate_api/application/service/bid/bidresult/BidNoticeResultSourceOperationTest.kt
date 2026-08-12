package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeResultSourceOperationTest {
    @Test
    @DisplayName("opening summary만 WINDOW 조회를 허용한다")
    fun supports_windowScope_allowsOnlyOpeningSummaryOperations() {
        val windowOperations =
            BidNoticeResultSourceOperation.entries.filter {
                it.supports(it.allowedBusinessTypes.first(), BidNoticeResultRequestScope.WINDOW)
            }

        assertThat(windowOperations).containsExactlyInAnyOrder(
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC,
        )
    }

    @Test
    @DisplayName("공통 참여업체·유찰·재입찰 operation은 모든 업무 유형을 허용한다")
    fun supports_commonDetailOperations_allowsEveryBusinessType() {
        val operations =
            listOf(
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING,
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID,
            )

        operations.forEach { operation ->
            assertThat(BidType.entries.all { operation.supports(it, BidNoticeResultRequestScope.BID_NOTICE) }).isTrue()
        }
    }

    @Test
    @DisplayName("업무별 final award와 reserve operation은 다른 업무 유형을 거부한다")
    fun supports_businessSpecificOperations_rejectsOtherBusinessTypes() {
        assertThat(
            BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_THNG.supports(
                BidType.CONSTRUCTION,
                BidNoticeResultRequestScope.BID_NOTICE,
            ),
        ).isFalse()
        assertThat(
            BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL.supports(
                BidType.SERVICE,
                BidNoticeResultRequestScope.BID_NOTICE,
            ),
        ).isFalse()
    }

    @Test
    @DisplayName("result binding operation과 notice binding operation의 target metadata가 계약과 일치한다")
    fun metadata_detailOperations_preservesTargetBinding() {
        assertThat(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT.targetBinding)
            .isEqualTo(BidNoticeResultTargetBinding.RESULT)
        assertThat(BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_SERVC.targetBinding)
            .isEqualTo(BidNoticeResultTargetBinding.NOTICE)
        assertThat(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL.versionPolicy)
            .isEqualTo(BidNoticeResultVersionPolicy.REQUIRED_INPUT_AT)
    }
}
