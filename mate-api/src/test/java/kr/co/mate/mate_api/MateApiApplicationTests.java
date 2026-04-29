package kr.co.mate.mate_api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("local")
@org.springframework.test.context.TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=none")
class MateApiApplicationTests {

	@Test
	void contextLoads() {
	}

}
