package kr.co.mate.mate_api.global.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class BaseEntityTest {

    private static final ZoneId ZONE_SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock FIXED_CLOCK = Clock.fixed(
            LocalDate.of(2026, 4, 28).atTime(21, 0).toInstant(ZoneOffset.ofHours(9)),
            ZONE_SEOUL
    );

    /**
     * BaseEntity는 abstract이므로, 테스트용 구체 클래스를 만든다.
     */
    static class TestEntity extends BaseEntity {
    }

    @Nested
    @DisplayName("Soft Delete — softDelete(Clock)")
    class SoftDelete {

        @DisplayName("softDelete 호출 시 deletedAt에 Clock 기준 시각이 설정된다")
        @Test
        void softDelete_setsDeletedAtFromClock() {
            TestEntity entity = new TestEntity();

            entity.softDelete(FIXED_CLOCK);

            assertThat(entity.getDeletedAt()).isEqualTo(LocalDateTime.of(2026, 4, 28, 21, 0));
            assertThat(entity.isDeleted()).isTrue();
        }

        @DisplayName("softDelete 전에는 deletedAt이 null이다")
        @Test
        void beforeSoftDelete_deletedAtIsNull() {
            TestEntity entity = new TestEntity();

            assertThat(entity.getDeletedAt()).isNull();
            assertThat(entity.isDeleted()).isFalse();
        }

        @DisplayName("다른 시간의 Clock을 사용하면 그 시각이 저장된다")
        @Test
        void softDelete_differentClock_usesThatTime() {
            Clock midnight = Clock.fixed(
                    LocalDate.of(2027, 1, 1).atStartOfDay().toInstant(ZoneOffset.ofHours(9)),
                    ZONE_SEOUL
            );
            TestEntity entity = new TestEntity();

            entity.softDelete(midnight);

            assertThat(entity.getDeletedAt()).isEqualTo(LocalDateTime.of(2027, 1, 1, 0, 0));
        }
    }

    @Nested
    @DisplayName("Restore — 삭제 복원")
    class Restore {

        @DisplayName("restore 호출 시 deletedAt이 null로 복원된다")
        @Test
        void restore_clearsDeletedAt() {
            TestEntity entity = new TestEntity();
            entity.softDelete(FIXED_CLOCK);

            entity.restore();

            assertThat(entity.getDeletedAt()).isNull();
            assertThat(entity.isDeleted()).isFalse();
        }

        @DisplayName("삭제되지 않은 엔티티에 restore를 호출해도 에러가 없다")
        @Test
        void restore_notDeleted_noError() {
            TestEntity entity = new TestEntity();

            entity.restore();

            assertThat(entity.isDeleted()).isFalse();
        }
    }
}
