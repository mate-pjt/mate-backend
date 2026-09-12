package kr.co.mate.mate_api.domain.bid.entity.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class NaraRangeCollectionProfileTest {
    @Test
    fun `detail acquisition never treats list missing-only as detail missing-only`() {
        assertThat(NaraRangeCollectionProfile.LIST_ONLY.permits(NaraRangeRequestMode.MISSING_ONLY)).isTrue()
        assertThat(NaraRangeCollectionProfile.LIST_ONLY.permits(NaraRangeRequestMode.FORCE)).isTrue()
        assertThat(NaraRangeCollectionProfile.LIST_WITH_DETAILS.permits(NaraRangeRequestMode.FORCE)).isTrue()
        assertThat(NaraRangeCollectionProfile.LIST_WITH_DETAILS.permits(NaraRangeRequestMode.MISSING_ONLY)).isFalse()
    }

    @Test
    fun `legacy list profile never enables detail operations`() {
        BidType.entries.forEach { business ->
            assertThat(NaraRangeCollectionProfile.LIST_ONLY.expectedOperations(setOf(business)))
                .containsExactly(NaraCollectionRunOperation.BID_NOTICE_LIST)
        }
    }

    @Test
    fun `construction excludes unsupported purchase and keeps A value inside base amount`() {
        assertThat(NaraRangeCollectionProfile.LIST_WITH_DETAILS.expectedOperations(setOf(BidType.CONSTRUCTION)))
            .containsExactly(
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
                NaraCollectionRunOperation.BASE_AMOUNT,
                NaraCollectionRunOperation.BID_RESULT,
            )
    }

    @Test
    fun `goods and service include purchase once in stable order`() {
        listOf(setOf(BidType.GOODS), setOf(BidType.SERVICE), BidType.entries.toSet(), BidType.entries.reversed().toSet())
            .forEach { businesses ->
                assertThat(NaraRangeCollectionProfile.LIST_WITH_DETAILS.expectedOperations(businesses))
                    .containsExactly(
                        NaraCollectionRunOperation.BID_NOTICE_LIST,
                        NaraCollectionRunOperation.LICENSE_LIMIT,
                        NaraCollectionRunOperation.PARTICIPATION_REGION,
                        NaraCollectionRunOperation.BASE_AMOUNT,
                        NaraCollectionRunOperation.PURCHASE_ITEM,
                        NaraCollectionRunOperation.BID_RESULT,
                    )
            }
    }

    @Test
    fun `empty business selection cannot create an executable profile`() {
        NaraRangeCollectionProfile.entries.forEach { profile ->
            assertThatThrownBy { profile.expectedOperations(emptySet()) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
