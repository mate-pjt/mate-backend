package kr.co.mate.mate_api.global.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CommonResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("데이터가 있는 성공 응답 생성 시 success=true, data가 포함된다")
    void success_withData() throws Exception {
        // given
        String testData = "테스트 데이터";

        // when
        CommonResponse<String> response = CommonResponse.success(testData);

        // then
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getData()).isEqualTo(testData);
        assertThat(response.getCode()).isNull();
        assertThat(response.getMessage()).isNull();
        assertThat(response.getTraceId()).isNull();

        // JSON 직렬화 검증 (@JsonInclude(NON_NULL) 작동 확인)
        String json = objectMapper.writeValueAsString(response);
        assertThat(json).contains("\"success\":true");
        assertThat(json).contains("\"data\":\"테스트 데이터\"");
        assertThat(json).doesNotContain("\"code\"");
        assertThat(json).doesNotContain("\"message\"");
        assertThat(json).doesNotContain("\"traceId\"");
    }

    @Test
    @DisplayName("데이터가 없는 성공 응답 생성 시 success=true, 나머지는 null이다")
    void success_withoutData() throws Exception {
        // when
        CommonResponse<Void> response = CommonResponse.success();

        // then
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getData()).isNull();

        String json = objectMapper.writeValueAsString(response);
        assertThat(json).isEqualTo("{\"success\":true}"); // NON_NULL 필터링 확인
    }

    @Test
    @DisplayName("실패 응답 생성 시 success=false, 에러 정보가 포함된다")
    void fail_withErrorInfo() throws Exception {
        // given
        String code = "C001";
        String message = "잘못된 요청입니다.";
        String traceId = "trace-1234";

        // when
        CommonResponse<Void> response = CommonResponse.fail(code, message, traceId);

        // then
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getData()).isNull();
        assertThat(response.getCode()).isEqualTo(code);
        assertThat(response.getMessage()).isEqualTo(message);
        assertThat(response.getTraceId()).isEqualTo(traceId);

        String json = objectMapper.writeValueAsString(response);
        assertThat(json).contains("\"success\":false");
        assertThat(json).contains("\"code\":\"C001\"");
        assertThat(json).contains("\"message\":\"잘못된 요청입니다.\"");
        assertThat(json).contains("\"traceId\":\"trace-1234\"");
        assertThat(json).doesNotContain("\"data\"");
    }
}
