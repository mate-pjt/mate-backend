package kr.co.mate.mate_api.global.config.runtime

import com.zaxxer.hikari.HikariDataSource
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.core.Ordered
import org.springframework.stereotype.Component

/** 스키마 확장 중 cached plan 오류만 복구하도록, 모든 새 물리 연결에 Backend 소유 정책을 적용한다. */
@Component
class RuntimeJdbcPreparedStatementPolicy :
    BeanPostProcessor,
    Ordered {
    /**
     * 외부 설정 바인딩이 끝난 뒤 고정 정책을 넣는다.
     * @return PriorityOrdered인 ConfigurationProperties 바인딩보다 늦은 순서
     */
    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

    /**
     * 최초 연결을 만들기 전에 pool 설정에 정책을 넣어 초기 연결과 보충 연결에 함께 적용한다.
     * @param bean 초기화 전 Bean; HikariDataSource만 정책 대상이다
     * @param beanName Spring이 관리하는 Bean 이름
     * @return 정책이 적용된 동일 Bean
     * @throws IllegalStateException pool이 이미 시작되어 생성 시점 정책을 보장할 수 없을 때
     */
    override fun postProcessBeforeInitialization(
        bean: Any,
        beanName: String,
    ): Any {
        if (bean is HikariDataSource) {
            // 시작한 pool의 연결 교체로 문제를 숨기지 않는다. 외부 driver 옵션 허용과도 별개다.
            check(bean.hikariPoolMXBean == null) { "JDBC 고정 정책은 Hikari pool 시작 전에 적용해야 합니다." }
            bean.addDataSourceProperty("autosave", "conservative")
        }
        return bean
    }
}
