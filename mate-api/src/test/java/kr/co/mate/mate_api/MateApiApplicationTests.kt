package kr.co.mate.mate_api

import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource

@Import(TestcontainersConfiguration::class)
@SpringBootTest
@ActiveProfiles("local")
@TestPropertySource(properties = ["spring.jpa.hibernate.ddl-auto=none"])
class MateApiApplicationTests {
    @Test
    fun contextLoads() {
    }
}
