package kr.co.mate.mate_api.domain.common.vo;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 이메일 Value Object.
 * <p>
 * 저장 형태: 소문자로 정규화된 이메일 (예: "user@example.com")
 * <p>
 * 생성 시 자동으로 소문자 변환 + RFC 5322 간이 형식 검증 수행.
 * 이메일의 대소문자 불일치로 인한 중복 가입 문제를 원천 차단합니다.
 */
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Email {

    /**
     * RFC 5322 간이 이메일 패턴.
     * 실무에서 사용되는 대부분의 이메일 주소를 커버합니다.
     */
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$"
    );

    @Column(name = "email", nullable = false, unique = true, length = 100)
    private String value;

    private Email(String value) {
        this.value = value;
    }

    /**
     * 이메일을 생성합니다.
     * 자동으로 소문자 정규화 및 형식 검증을 수행합니다.
     *
     * @param rawValue 이메일 원시값 (예: "User@Example.COM")
     * @return Email 인스턴스
     * @throws IllegalArgumentException 형식이 올바르지 않을 시
     */
    public static Email of(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            throw new IllegalArgumentException("이메일은 필수입니다.");
        }

        String normalized = rawValue.strip().toLowerCase(Locale.ROOT);

        if (!EMAIL_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("유효하지 않은 이메일 형식입니다: " + rawValue);
        }

        return new Email(normalized);
    }

    /**
     * 이메일의 로컬파트(@ 앞부분)를 반환합니다.
     */
    public String localPart() {
        return value.substring(0, value.indexOf('@'));
    }

    /**
     * 이메일의 도메인(@뒷부분)을 반환합니다.
     */
    public String domain() {
        return value.substring(value.indexOf('@') + 1);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Email email = (Email) o;
        return Objects.equals(value, email.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
