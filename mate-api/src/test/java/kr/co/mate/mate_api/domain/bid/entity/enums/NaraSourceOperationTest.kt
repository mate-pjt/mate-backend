package kr.co.mate.mate_api.domain.bid.entity.enums

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class NaraSourceOperationTest {
    @Test
    @DisplayName("공고 목록 source operation은 공사·물품·용역 업무 유형의 단일 매핑 원천이다")
    fun bidType_allSupportedOperations_mapsExactly() {
        assertThat(NaraSourceOperation.entries.associateWith { it.bidType })
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK to BidType.CONSTRUCTION,
                    NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG to BidType.GOODS,
                    NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_SERVC to BidType.SERVICE,
                ),
            )
    }
}
