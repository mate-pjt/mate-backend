package kr.co.mate.mate_api.global.common

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class BaseEntityTest {
    companion object {
        private val ZONE_SEOUL = ZoneId.of("Asia/Seoul")
        private val FIXED_CLOCK =
            Clock.fixed(
                LocalDate.of(2026, 4, 28).atTime(21, 0).toInstant(ZoneOffset.ofHours(9)),
                ZONE_SEOUL,
            )
    }

    class TestEntity : BaseEntity()

    @Nested
    @DisplayName("Soft Delete — softDelete(Clock)")
    inner class SoftDelete {
        @DisplayName("softDelete 호출 시 deletedAt에 Clock 기준 시각이 설정된다")
        @Test
        fun softDelete_setsDeletedAtFromClock() {
            val entity = TestEntity()
            entity.softDelete(FIXED_CLOCK)

            assertThat(entity.deletedAt).isEqualTo(LocalDateTime.of(2026, 4, 28, 21, 0))
            assertThat(entity.isDeleted).isTrue()
        }

        @DisplayName("softDelete 전에는 deletedAt이 null이다")
        @Test
        fun beforeSoftDelete_deletedAtIsNull() {
            val entity = TestEntity()

            assertThat(entity.deletedAt).isNull()
            assertThat(entity.isDeleted).isFalse()
        }

        @DisplayName("다른 시간의 Clock을 사용하면 그 시각이 저장된다")
        @Test
        fun softDelete_differentClock_usesThatTime() {
            val midnight =
                Clock.fixed(
                    LocalDate.of(2027, 1, 1).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
                    ZONE_SEOUL,
                )
            val entity = TestEntity()

            entity.softDelete(midnight)

            assertThat(entity.deletedAt).isEqualTo(LocalDateTime.of(2027, 1, 1, 0, 0))
        }
    }

    @Nested
    @DisplayName("Restore — 삭제 복원")
    inner class Restore {
        @DisplayName("restore 호출 시 deletedAt이 null로 복원된다")
        @Test
        fun restore_clearsDeletedAt() {
            val entity = TestEntity()
            entity.softDelete(FIXED_CLOCK)

            entity.restore()

            assertThat(entity.deletedAt).isNull()
            assertThat(entity.isDeleted).isFalse()
        }

        @DisplayName("삭제되지 않은 엔티티에 restore를 호출해도 에러가 없다")
        @Test
        fun restore_notDeleted_noError() {
            val entity = TestEntity()
            entity.restore()

            assertThat(entity.isDeleted).isFalse()
        }
    }
}
