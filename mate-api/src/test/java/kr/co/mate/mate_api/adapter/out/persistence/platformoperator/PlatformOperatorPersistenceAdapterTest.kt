package kr.co.mate.mate_api.adapter.out.persistence.platformoperator

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.platformoperator.PlatformOperatorPort
import kr.co.mate.mate_api.application.port.out.platformoperator.command.PlatformOperatorInsertCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class PlatformOperatorPersistenceAdapterTest {
    @Autowired
    private lateinit var platformOperatorPort: PlatformOperatorPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE platform_operators RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("PlatformOperator를 정규화해 저장하고 모든 DB 필드를 반환한다")
    fun insert_rawValues_normalizesAndReturnsRecord() {
        val createdAt = OffsetDateTime.parse("2026-08-08T10:00:00+09:00")

        val inserted =
            platformOperatorPort.insert(
                command(
                    loginId = "  Mate.Operator  ",
                    passwordHash = "  encoded-hash  ",
                    name = "  Mate 운영자  ",
                    createdAt = createdAt,
                ),
            )

        assertThat(inserted.id).isPositive()
        assertThat(inserted.loginId).isEqualTo("mate.operator")
        assertThat(inserted.passwordHash).isEqualTo("  encoded-hash  ")
        assertThat(inserted.name).isEqualTo("Mate 운영자")
        assertThat(inserted.createdAt).isEqualTo(createdAt)
        assertThat(inserted.updatedAt).isEqualTo(createdAt)
    }

    @Test
    @DisplayName("ID와 정규화 전 loginId로 같은 PlatformOperator를 조회한다")
    fun findByIdAndLoginId_existingOperator_returnsRecord() {
        val inserted = platformOperatorPort.insert(command())

        val foundById = platformOperatorPort.findById(inserted.id)
        val foundByLoginId = platformOperatorPort.findByLoginId("  MATE.OPERATOR  ")

        assertThat(foundById).isEqualTo(inserted)
        assertThat(foundByLoginId).isEqualTo(inserted)
    }

    @Test
    @DisplayName("존재하지 않는 ID와 loginId는 null을 반환한다")
    fun find_missingOperator_returnsNull() {
        assertThat(platformOperatorPort.findById(0L)).isNull()
        assertThat(platformOperatorPort.findById(Long.MAX_VALUE)).isNull()
        assertThat(platformOperatorPort.findByLoginId("missing.operator")).isNull()
    }

    @Test
    @DisplayName("정규화 결과가 같은 loginId는 DB unique 제약으로 거부된다")
    fun insert_duplicateNormalizedLoginId_throwsDataIntegrityViolation() {
        platformOperatorPort.insert(command(loginId = "Mate.Operator"))

        assertThatThrownBy { platformOperatorPort.insert(command(loginId = " mate.operator ")) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    @DisplayName("잘못된 PlatformOperator 입력은 SQL 실행 전에 거부된다")
    fun insert_invalidValues_throwsInvalidInput() {
        val invalidCommands =
            listOf(
                command(loginId = "   "),
                command(passwordHash = "   "),
                command(name = "   "),
            )

        invalidCommands.forEach { invalidCommand ->
            assertThatThrownBy { platformOperatorPort.insert(invalidCommand) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM platform_operators", Int::class.java)).isZero()
    }

    @Test
    @DisplayName("잘못된 loginId 조회는 같은 정규화 규칙으로 거부된다")
    fun findByLoginId_invalidValue_throwsInvalidInput() {
        assertThatThrownBy { platformOperatorPort.findByLoginId("   ") }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
    }

    private fun command(
        loginId: String = "mate.operator",
        passwordHash: String = "encoded-hash",
        name: String = "Mate 운영자",
        createdAt: OffsetDateTime = OffsetDateTime.parse("2026-08-08T10:00:00+09:00"),
    ): PlatformOperatorInsertCommand =
        PlatformOperatorInsertCommand(
            loginId = loginId,
            passwordHash = passwordHash,
            name = name,
            createdAt = createdAt,
        )
}
