package kr.co.mate.mate_api.domain.bid.entity.enums

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class BidNoticeListSourcePayloadFailureResolutionStatusTest {
    @Test
    @DisplayName("source payload failure resolution status exposes stable database names")
    fun entries_exposeStableDatabaseNames() {
        val names = BidNoticeListSourcePayloadFailureResolutionStatus.entries.map { it.name }

        assertThat(names).containsExactly("OPEN", "RESOLVED", "IGNORED")
    }
}
