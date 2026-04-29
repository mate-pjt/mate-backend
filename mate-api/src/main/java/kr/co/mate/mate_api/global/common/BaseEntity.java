package kr.co.mate.mate_api.global.common;

import jakarta.persistence.Column;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.MappedSuperclass;
import lombok.Getter;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Clock;
import java.time.LocalDateTime;

@MappedSuperclass
@EntityListeners(AuditingEntityListener.class)
@Getter
public abstract class BaseEntity {

    @CreatedDate
    @Column(updatable = false)
    private LocalDateTime createdAt;

    @LastModifiedDate
    private LocalDateTime updatedAt;

    /**
     * Soft Delete 시점.
     * null이면 활성 상태, 값이 있으면 삭제된 상태.
     * 개인정보보호법에 따라 이 시점 기준 보유 기간(3년) 이후 실제 파기 처리.
     */
    private LocalDateTime deletedAt;

    /**
     * Soft Delete를 수행합니다.
     *
     * @param clock 시간 기준 (테스트 시 Clock.fixed()로 고정 가능)
     */
    public void softDelete(Clock clock) {
        this.deletedAt = LocalDateTime.now(clock);
    }

    /**
     * 삭제 상태를 복원합니다.
     */
    public void restore() {
        this.deletedAt = null;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }
}
