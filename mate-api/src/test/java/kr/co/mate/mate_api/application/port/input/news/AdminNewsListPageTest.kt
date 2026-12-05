package kr.co.mate.mate_api.application.port.input.news

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AdminNewsListPageTest {
    @Test
    fun `마지막 페이지 앞에서만 다음 페이지가 있고 page가 Int 최댓값이어도 넘치지 않는다`() {
        assertThat(AdminNewsListPage(emptyList(), 1, 5, 11).hasNext).isTrue()
        assertThat(AdminNewsListPage(emptyList(), 2, 5, 11).hasNext).isFalse()
        assertThat(AdminNewsListPage(emptyList(), Int.MAX_VALUE, 1, 3).hasNext).isFalse()
    }
}
