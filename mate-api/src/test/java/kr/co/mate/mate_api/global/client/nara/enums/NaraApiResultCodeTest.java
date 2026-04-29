package kr.co.mate.mate_api.global.client.nara.enums;

import kr.co.mate.mate_api.global.exception.MateException;
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NaraApiResultCodeTest {

    @Test
    @DisplayName("00 정상, 03 데이터없음 코드는 예외를 발생시키지 않는다")
    void normalCodes_ShouldNotThrowException() {
        // given
        NaraApiResultCode normalCode = NaraApiResultCode.from("00");
        NaraApiResultCode noDataCode = NaraApiResultCode.from("03");

        // when & then
        // 예외가 발생하지 않으면 테스트 성공
        normalCode.validate("정상 응답");
        noDataCode.validate("데이터 없음");
    }

    @Test
    @DisplayName("22 트래픽 제한 초과 코드는 API_RATE_LIMIT_EXCEEDED 예외를 발생시킨다")
    void rateLimitCode_ShouldThrowRateLimitException() {
        // given
        NaraApiResultCode rateLimitCode = NaraApiResultCode.from("22");

        // when & then
        assertThatThrownBy(() -> rateLimitCode.validate("일일 트래픽 초과"))
                .isInstanceOf(MateException.class)
                .satisfies(e -> {
                    MateException mateException = (MateException) e;
                    assertThat(mateException.getErrorCode()).isEqualTo(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED);
                    assertThat(mateException.getMessage()).contains("일일 트래픽 초과");
                });
    }

    @Test
    @DisplayName("10, 11, 20 등 인증 관련 에러 코드는 API_INVALID_KEY 예외를 발생시킨다")
    void invalidKeyCodes_ShouldThrowInvalidKeyException() {
        // given
        String[] invalidKeyCodes = {"10", "11", "12", "20", "21", "30", "31", "32", "33"};

        for (String code : invalidKeyCodes) {
            NaraApiResultCode resultCode = NaraApiResultCode.from(code);

            // when & then
            assertThatThrownBy(() -> resultCode.validate("인증 에러 메시지"))
                    .isInstanceOf(MateException.class)
                    .satisfies(e -> {
                        MateException mateException = (MateException) e;
                        assertThat(mateException.getErrorCode()).isEqualTo(NaraApiErrorCode.API_INVALID_KEY);
                        assertThat(mateException.getMessage()).contains(resultCode.getDescription());
                    });
        }
    }

    @Test
    @DisplayName("01, 02, 04, 05 등의 서버/시스템 에러 코드는 API_SERVER_ERROR 예외를 발생시킨다")
    void serverErrorCodes_ShouldThrowServerErrorException() {
        // given
        String[] serverErrorCodes = {"01", "02", "04", "05"};

        for (String code : serverErrorCodes) {
            NaraApiResultCode resultCode = NaraApiResultCode.from(code);

            // when & then
            assertThatThrownBy(() -> resultCode.validate("서버 에러 메시지"))
                    .isInstanceOf(MateException.class)
                    .satisfies(e -> {
                        MateException mateException = (MateException) e;
                        assertThat(mateException.getErrorCode()).isEqualTo(NaraApiErrorCode.API_SERVER_ERROR);
                        assertThat(mateException.getMessage()).contains(resultCode.getDescription());
                    });
        }
    }

    @Test
    @DisplayName("목록에 없는 매직 넘버(예: 99, 88)는 UNKNOWN으로 매핑되어 API_SERVER_ERROR 예외를 발생시킨다")
    void unknownCode_ShouldThrowServerErrorException() {
        // given
        NaraApiResultCode unknownCode = NaraApiResultCode.from("88");

        // when & then
        assertThat(unknownCode).isEqualTo(NaraApiResultCode.UNKNOWN);
        
        assertThatThrownBy(() -> unknownCode.validate("알 수 없는 에러 발생"))
                .isInstanceOf(MateException.class)
                .satisfies(e -> {
                    MateException mateException = (MateException) e;
                    assertThat(mateException.getErrorCode()).isEqualTo(NaraApiErrorCode.API_SERVER_ERROR);
                    assertThat(mateException.getMessage()).contains("알 수 없는 에러");
                });
    }
}
