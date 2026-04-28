package kr.co.mate.mate_api.global.config;

import kr.co.mate.mate_api.global.config.properties.JwtProperties;
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("local")
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class PropertiesBindingTest {

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private NaraMarketProperties naraMarketProperties;

    @Test
    @DisplayName("JWT 설정이 application-api.yml에서 정상적으로 바인딩된다")
    void jwtPropertiesBinding() {
        assertThat(jwtProperties).isNotNull();
        assertThat(jwtProperties.secret()).isNotBlank();
        assertThat(jwtProperties.accessTokenExpiry()).isGreaterThan(0);
        assertThat(jwtProperties.refreshTokenExpiry()).isGreaterThan(0);
        assertThat(jwtProperties.refreshTokenExpiry()).isGreaterThan(jwtProperties.accessTokenExpiry());
    }

    @Test
    @DisplayName("나라장터 API 설정이 application-api.yml에서 정상적으로 바인딩된다")
    void naraMarketPropertiesBinding() {
        assertThat(naraMarketProperties).isNotNull();
        assertThat(naraMarketProperties.baseUrl()).isEqualTo("https://apis.data.go.kr/1230000");
        assertThat(naraMarketProperties.serviceKey()).isNotBlank();
        assertThat(naraMarketProperties.pageSize()).isEqualTo(100);
    }
}
