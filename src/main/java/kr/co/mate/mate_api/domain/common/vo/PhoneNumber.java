package kr.co.mate.mate_api.domain.common.vo;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 대한민국 전화번호 Value Object.
 * <p>
 * 저장 형태: 하이픈 제거된 숫자 (예: "01012345678")
 * 표시 형태: "010-1234-5678" (formatted() 메서드)
 * <p>
 * 휴대폰(010) 및 유선전화(02, 031~064) 모두 지원합니다.
 */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PhoneNumber {

    /**
     * 한국 전화번호 패턴 (하이픈 제거 후):
     * 휴대폰: 010 + 8자리
     * 서울 유선: 02 + 7~8자리
     * 지방 유선: 0XX + 7~8자리
     */
    private static final Pattern KOREAN_PHONE = Pattern.compile(
            "^(010\\d{8}|02\\d{7,8}|0[3-6]\\d{8,9})$"
    );

    @Column(name = "phone", nullable = false, length = 20)
    private String value;

    private PhoneNumber(String value) {
        this.value = value;
    }

    /**
     * 전화번호를 생성합니다.
     * 하이픈, 공백 등이 포함되어 있어도 자동으로 제거하며, 한국 전화번호 형식을 검증합니다.
     *
     * @param rawValue 전화번호 원시값 (예: "010-1234-5678" 또는 "01012345678")
     * @return PhoneNumber 인스턴스
     * @throws IllegalArgumentException 형식이 올바르지 않을 시
     */
    public static PhoneNumber of(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalArgumentException("전화번호는 필수입니다.");
        }

        String stripped = rawValue.replaceAll("[\\-\\s]", "");

        if (!KOREAN_PHONE.matcher(stripped).matches()) {
            throw new IllegalArgumentException("유효하지 않은 전화번호 형식입니다: " + rawValue);
        }

        return new PhoneNumber(stripped);
    }

    /**
     * 화면 표시용 포맷 (예: "010-1234-5678", "02-1234-5678")
     */
    public String formatted() {
        if (value.startsWith("02")) {
            // 서울 지역번호
            if (value.length() == 9) {
                return value.substring(0, 2) + "-" + value.substring(2, 5) + "-" + value.substring(5);
            }
            return value.substring(0, 2) + "-" + value.substring(2, 6) + "-" + value.substring(6);
        }
        // 휴대폰 및 기타 지역번호 (3자리)
        return value.substring(0, 3) + "-" + value.substring(3, 7) + "-" + value.substring(7);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PhoneNumber that = (PhoneNumber) o;
        return Objects.equals(value, that.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    @Override
    public String toString() {
        return formatted();
    }
}
