package kr.co.mate.mate_api.global.config.runtime

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class RuntimeDatabaseBoundaryTest {
    @Test
    fun `prod accepts exact DB app account and verify full TLS`() {
        assertThatCode {
            RuntimeDatabaseBoundary.validate(
                "prod",
                "jdbc:postgresql://db.test.invalid:5432/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem",
                "mate_prod_app",
            )
        }.doesNotThrowAnyException()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "jdbc:postgresql://db.test.invalid/mate_test?sslmode=verify-full&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=verify-full&sslmode=disable&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=disable&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=require&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=verify-full",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem&user=admin",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem&password=SECRET-PASSWORD",
            "jdbc:postgresql://one.test.invalid,two.test.invalid/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem",
            "jdbc:postgresql://user:SECRET-PASSWORD@db.test.invalid/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid/mate_%70rod?sslmode=verify-full&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid:0/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem",
            "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=verify-full&sslrootcert=%2Fca.pem",
        ],
    )
    fun `unsafe prod URL variants cannot bypass database and TLS policy`(url: String) {
        assertThatThrownBy { RuntimeDatabaseBoundary.validate("prod", url, "mate_prod_app") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("spring.datasource.url")
            .isInstanceOfSatisfying(IllegalStateException::class.java) {
                assertThat(it.stackTraceToString()).doesNotContain("SECRET-PASSWORD")
            }
    }

    @ParameterizedTest
    @ValueSource(strings = ["mate_admin", "mate_test_app", "mate_prod_owner", "mate_prod_app "])
    fun `prod rejects non application account`(username: String) {
        assertThatThrownBy {
            RuntimeDatabaseBoundary.validate(
                "prod",
                "jdbc:postgresql://db.test.invalid/mate_prod?sslmode=verify-full&sslrootcert=/ca.pem",
                username,
            )
        }.hasMessageContaining("spring.datasource.username")
    }
}
