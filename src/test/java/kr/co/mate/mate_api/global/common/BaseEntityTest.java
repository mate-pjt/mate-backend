package kr.co.mate.mate_api.global.common;

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("local")
@Transactional
@TestPropertySource(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
class BaseEntityTest {

    @Autowired
    private EntityManager em;

    @Entity
    @Table(name = "dummy_entity_for_test")
    static class DummyEntity extends BaseEntity {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;
        private String name;

        protected DummyEntity() {}
        public DummyEntity(String name) { this.name = name; }
        public void setName(String name) { this.name = name; }
        public Long getId() { return id; }
    }

    @Test
    @DisplayName("엔티티 저장 시 createdAt과 updatedAt이 자동으로 세팅된다")
    void testAuditing_onCreate() {
        // given
        DummyEntity entity = new DummyEntity("테스트");

        // when
        em.persist(entity);
        em.flush();

        // then
        assertThat(entity.getCreatedAt()).isNotNull();
        assertThat(entity.getUpdatedAt()).isNotNull();
        assertThat(entity.getCreatedAt()).isEqualTo(entity.getUpdatedAt());
    }

    @Test
    @DisplayName("엔티티 수정 시 updatedAt만 갱신된다")
    void testAuditing_onUpdate() throws InterruptedException {
        // given
        DummyEntity entity = new DummyEntity("초기값");
        em.persist(entity);
        em.flush();
        var originalCreatedAt = entity.getCreatedAt();
        var originalUpdatedAt = entity.getUpdatedAt();

        // 약간의 지연 (시간 차이를 위해)
        Thread.sleep(100);

        // when
        entity.setName("수정값");
        em.flush();

        // then
        assertThat(entity.getCreatedAt()).isEqualTo(originalCreatedAt);
        assertThat(entity.getUpdatedAt()).isAfter(originalUpdatedAt);
    }
}
