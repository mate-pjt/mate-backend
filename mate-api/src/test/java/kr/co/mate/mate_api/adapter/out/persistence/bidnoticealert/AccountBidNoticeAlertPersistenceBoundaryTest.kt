package kr.co.mate.mate_api.adapter.out.persistence.bidnoticealert

import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeProgressConditionFactory
import kr.co.mate.mate_api.adapter.out.persistence.bid.BidNoticeUserPublicationConditionFactory
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertLifecyclePort
import kr.co.mate.mate_api.application.port.out.bidnoticealert.AccountBidNoticeAlertManagedListQueryPort
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.Test

class AccountBidNoticeAlertPersistenceBoundaryTest {
    @Test
    fun `lifecycle mutation boundary depends only on DSL and exposes no managed list query`() {
        assertThat(AccountBidNoticeAlertLifecyclePort::class.java.declaredMethods.map { it.name })
            .containsExactlyInAnyOrder("activate", "deactivate", "deactivateAll", "find")
        assertThat(AccountBidNoticeAlertLifecyclePersistenceAdapter::class.java.interfaces)
            .containsExactly(AccountBidNoticeAlertLifecyclePort::class.java)
        assertThat(
            AccountBidNoticeAlertLifecyclePersistenceAdapter::class.java
                .constructors
                .single()
                .parameterTypes,
        ).containsExactly(DSLContext::class.java)
    }

    @Test
    fun `managed list query boundary owns classification dependencies separately`() {
        assertThat(AccountBidNoticeAlertManagedListQueryPort::class.java.declaredMethods.map { it.name })
            .containsExactlyInAnyOrder("findPage", "countByCategory")
        assertThat(AccountBidNoticeAlertManagedListQueryPersistenceAdapter::class.java.interfaces)
            .containsExactly(AccountBidNoticeAlertManagedListQueryPort::class.java)
        assertThat(
            AccountBidNoticeAlertManagedListQueryPersistenceAdapter::class.java
                .constructors
                .single()
                .parameterTypes,
        ).containsExactly(
            DSLContext::class.java,
            BidNoticeProgressConditionFactory::class.java,
            AccountBidNoticeAlertCategoryConditionFactory::class.java,
            BidNoticeUserPublicationConditionFactory::class.java,
        )
    }
}
