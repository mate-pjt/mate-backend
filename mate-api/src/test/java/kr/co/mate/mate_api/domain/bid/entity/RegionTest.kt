package kr.co.mate.mate_api.domain.bid.entity

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class RegionTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("최상위 Region을 생성하면 code, name, depth가 보존되고 parent는 null이다")
        @Test
        fun rootRegion_success() {
            val region =
                Region(
                    code = "11",
                    name = "서울특별시",
                    depth = 1,
                )

            assertThat(region.code).isEqualTo("11")
            assertThat(region.name).isEqualTo("서울특별시")
            assertThat(region.depth).isEqualTo(1)
            assertThat(region.parent).isNull()
            assertThat(region.id).isNull()
        }

        @DisplayName("하위 Region을 생성하면 parent가 보존된다")
        @Test
        fun childRegion_success() {
            val parent = Region(code = "11", name = "서울특별시", depth = 1)

            val child =
                Region(
                    code = "11680",
                    name = "강남구",
                    depth = 2,
                    parent = parent,
                )

            assertThat(child.code).isEqualTo("11680")
            assertThat(child.name).isEqualTo("강남구")
            assertThat(child.depth).isEqualTo(2)
            assertThat(child.parent).isEqualTo(parent)
            assertThat(child.id).isNull()
        }
    }
}
