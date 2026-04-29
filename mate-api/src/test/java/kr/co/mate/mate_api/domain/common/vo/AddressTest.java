package kr.co.mate.mate_api.domain.common.vo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AddressTest {

    @Nested
    @DisplayName("Builder 생성")
    class BuilderCreate {

        @DisplayName("모든 필드를 포함하여 Address를 생성한다")
        @Test
        void builder_allFields_success() {
            Address address = Address.builder()
                    .zipCode("06134")
                    .baseAddress("서울특별시 강남구 테헤란로")
                    .detailAddress("메이트빌딩 3층")
                    .build();

            assertThat(address.getZipCode()).isEqualTo("06134");
            assertThat(address.getBaseAddress()).isEqualTo("서울특별시 강남구 테헤란로");
            assertThat(address.getDetailAddress()).isEqualTo("메이트빌딩 3층");
        }

        @DisplayName("상세주소 없이 Address를 생성할 수 있다")
        @Test
        void builder_withoutDetailAddress_success() {
            Address address = Address.builder()
                    .zipCode("06134")
                    .baseAddress("서울특별시 강남구 테헤란로")
                    .build();

            assertThat(address.getZipCode()).isEqualTo("06134");
            assertThat(address.getBaseAddress()).isEqualTo("서울특별시 강남구 테헤란로");
            assertThat(address.getDetailAddress()).isNull();
        }

        @DisplayName("모든 필드가 null이어도 Address를 생성할 수 있다 (선택 필드)")
        @Test
        void builder_allNull_success() {
            Address address = Address.builder().build();

            assertThat(address.getZipCode()).isNull();
            assertThat(address.getBaseAddress()).isNull();
            assertThat(address.getDetailAddress()).isNull();
        }
    }
}
