package kr.co.mate.mate_api.application.service.companydocument

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companydocument.CompanyDocumentProcessingPersistenceAdapter
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentObjectInspection
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPresignCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStoragePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageVersionId
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.support.companymembership.MembershipChangeContractFixture
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** 등록을 끝내지 못한 계정이 다른 기기에서 자기 서류를 찾아 교체하거나 삭제하고 다시 시작하는 흐름을 실제 HTTP·DB로 확인한다. */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CompanyDocumentResumeHttpIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var issuer: AccessTokenIssuerPort

    @Autowired private lateinit var sessions: AccountLoginSessionPort

    @Autowired private lateinit var clock: Clock

    /** 사용자가 창을 닫거나 기기를 바꿀 수 있는 지점이다. */
    enum class InterruptedAt(
        val storedStatus: String,
    ) {
        UPLOAD_SESSION_ALIVE("UPLOAD_READY"),
        UPLOAD_SESSION_EXPIRED("UPLOAD_READY"),
        OCR_PENDING("OCR_PENDING"),
        OCR_PROCESSING("OCR_PROCESSING"),
        OCR_FAILED("OCR_FAILED"),
    }

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
    }

    @ParameterizedTest
    @EnumSource(InterruptedAt::class)
    @DisplayName("끊긴 서류를 id 없이 찾아 새 파일로 교체할 수 있고, 다른 계정에는 보이지 않는다")
    fun interruptedDocument_isFoundOnlyByOwnerAndReplaced(state: InterruptedAt) {
        val owner = bearer("owner")
        val other = bearer("other")
        val started = interrupt(owner, state)
        send(startRequest(), owner).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("COMPANY_DOCUMENT_VERSION_CONFLICT"))

        val found = inProgress(owner)

        assertThat(found["documentId"].asString()).isEqualTo(started["documentId"].asString())
        assertThat(found["versionId"].asString()).isEqualTo(started["versionId"].asString())
        assertThat(found["status"].asString()).isEqualTo(state.storedStatus)
        assertThat(found["current"].asBoolean()).isTrue()
        assertNothingInProgress(other)

        val replaced = data(send(replaceRequest(found), owner).andExpect(status().isCreated))
        val candidate = inProgress(owner)
        assertThat(candidate["versionId"].asString()).isEqualTo(replaced["versionId"].asString())
        assertThat(candidate["versionNumber"].asInt()).isEqualTo(2)
        // 교체 후보를 볼 때는 current=false이므로 다음 교체 기준은 판본 이력에서 찾는다.
        assertThat(candidate["current"].asBoolean()).isFalse()
    }

    @ParameterizedTest
    @EnumSource(InterruptedAt::class)
    @DisplayName("끊긴 서류를 id 없이 찾아 삭제하면 처음부터 다시 등록할 수 있다")
    fun interruptedDocument_isDeletedAndStartedAgain(state: InterruptedAt) {
        val owner = bearer("owner")
        interrupt(owner, state)
        val found = inProgress(owner)

        send(delete("/api/v1/company-documents/{id}", found["documentId"].asString()), owner).andExpect(status().isOk)

        assertNothingInProgress(owner)
        val restarted = data(send(startRequest(), owner).andExpect(status().isCreated))
        assertThat(inProgress(owner)["documentId"].asString())
            .isEqualTo(restarted["documentId"].asString())
            .isNotEqualTo(found["documentId"].asString())
    }

    @Test
    @DisplayName("회사에 연결된 서류는 구성원이 상태를 볼 수 있어도 진행 중인 서류로 돌려주지 않는다")
    fun attachedDocument_isNotInProgress() {
        val owner = bearer("owner")
        val documentId = data(send(startRequest(), owner).andExpect(status().isCreated))["documentId"].asString()
        val fixture = MembershipChangeContractFixture(jdbc)
        val member = fixture.member(fixture.company())
        jdbc.update(
            "UPDATE company_documents SET company_id=?, owner_account_id=? WHERE id=?",
            member.company,
            member.account,
            UUID.fromString(documentId),
        )
        val memberBearer = session(member.account)

        send(get("/api/v1/company-documents/{id}", documentId), memberBearer).andExpect(status().isOk)
        assertNothingInProgress(memberBearer)
    }

    @Test
    @DisplayName("서류를 찾고 상태를 읽는 사이 회사 등록이 끝나도 섞이지 않게 한 번의 조회로 끝낸다")
    fun getInProgress_readsDocumentInSingleStatement() {
        val owner = bearer("owner")
        val started = data(send(startRequest(), owner).andExpect(status().isCreated))
        val accountId = requireNotNull(jdbc.queryForObject("SELECT id FROM accounts WHERE name='owner'", Long::class.java))
        val statements = AtomicInteger()
        val listener =
            object : DefaultExecuteListener() {
                override fun executeStart(ctx: ExecuteContext) {
                    statements.incrementAndGet()
                }
            }
        val countingDsl = DSL.using(dsl.configuration().derive(DefaultExecuteListenerProvider(listener)))
        val service = CompanyDocumentProcessingService(CompanyDocumentProcessingPersistenceAdapter(countingDsl), clock)

        val found = service.getInProgress(accountId)

        assertThat(found?.documentId.toString()).isEqualTo(started["documentId"].asString())
        assertThat(statements.get()).isEqualTo(1)
    }

    /** 실제 등록 API로 서류를 만든 뒤 지정한 처리 단계에서 멈춘 상태로 바꾼다. */
    private fun interrupt(
        bearer: String,
        state: InterruptedAt,
    ): JsonNode {
        val started = data(send(startRequest(), bearer).andExpect(status().isCreated))
        val versionId = UUID.fromString(started["versionId"].asString())
        when (state) {
            InterruptedAt.UPLOAD_SESSION_ALIVE -> Unit
            InterruptedAt.UPLOAD_SESSION_EXPIRED ->
                jdbc.update(
                    """
                    UPDATE company_document_versions
                    SET created_at=created_at-interval '1 hour', updated_at=updated_at-interval '1 hour',
                        upload_url_issued_at=upload_url_issued_at-interval '1 hour',
                        upload_url_expires_at=upload_url_expires_at-interval '1 hour',
                        upload_session_expires_at=upload_session_expires_at-interval '1 hour'
                    WHERE id=?
                    """.trimIndent(),
                    versionId,
                )
            else -> {
                val failed = state == InterruptedAt.OCR_FAILED
                jdbc.update(
                    """
                    UPDATE company_document_versions
                    SET status=?, confirmed_content_type=declared_content_type, confirmed_size_bytes=declared_size_bytes,
                        storage_version_id='source-version', storage_encryption='AES256', storage_uploaded_at=now(),
                        upload_confirmed_at=now(), quarantine_storage_bucket=storage_bucket, quarantine_storage_key=storage_key,
                        quarantine_storage_version_id='source-version', updated_at=now(),
                        failure_code=?, ocr_retry_expires_at=CASE WHEN ? THEN now()+interval '24 hours' END
                    WHERE id=?
                    """.trimIndent(),
                    state.storedStatus,
                    if (failed) "PROCESSING_TIMEOUT" else null,
                    failed,
                    versionId,
                )
            }
        }
        return started
    }

    private fun inProgress(bearer: String): JsonNode = data(send(get(IN_PROGRESS), bearer).andExpect(status().isOk))

    private fun assertNothingInProgress(bearer: String) {
        send(get(IN_PROGRESS), bearer).andExpect(status().isNoContent).andExpect(content().string(""))
    }

    private fun startRequest() = upload(post("/api/v1/company-documents"), "\"documentType\":\"BUSINESS_REGISTRATION\"")

    private fun replaceRequest(found: JsonNode) =
        upload(
            post("/api/v1/company-documents/{id}/versions", found["documentId"].asString()),
            "\"replacesVersionId\":\"${found["versionId"].asString()}\"",
        )

    private fun upload(
        request: MockHttpServletRequestBuilder,
        field: String,
    ) = request
        .header("Idempotency-Key", UUID.randomUUID())
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            "{$field,\"originalFilename\":\"document.pdf\",\"contentType\":\"application/pdf\"," +
                "\"sizeBytes\":1024,\"sha256\":\"${"a".repeat(64)}\"}",
        )

    private fun send(
        request: MockHttpServletRequestBuilder,
        bearer: String,
    ) = mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer))

    private fun data(result: ResultActions): JsonNode = JSON.readTree(result.andReturn().response.contentAsString)["data"]

    private fun bearer(name: String): String {
        val accountId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO accounts(email,name,status) VALUES (?,?,'ACTIVE') RETURNING id",
                    Long::class.java,
                    "$name@example.invalid",
                    name,
                ),
            )
        return session(accountId)
    }

    private fun session(accountId: Long): String {
        val now = OffsetDateTime.now(clock)
        val sessionId = UUID.randomUUID()
        sessions.insert(
            AccountLoginSessionInsertCommand(
                sessionId,
                accountId,
                AuthClientType.WEB,
                "synthetic-session-digest-$sessionId",
                now.plusHours(1),
                now,
                null,
                null,
                null,
                now,
            ),
        )
        return "Bearer " + issuer.issue(AccessTokenIssueCommand(accountId, sessionId, now)).value
    }

    /** 테스트에는 저장소 인증 정보가 없어 업로드 위치와 서명만 가짜로 만든다. 등록·교체·삭제와 DB는 실제 코드를 쓴다. */
    @TestConfiguration(proxyBeanMethods = false)
    class FakeStorageConfiguration {
        @Bean
        @Primary
        fun fakeUploadStorage(): CompanyDocumentStoragePort =
            object : CompanyDocumentStoragePort {
                override fun resolveUploadLocation(
                    documentId: UUID,
                    versionId: UUID,
                    createdAt: OffsetDateTime,
                ) = CompanyDocumentStorageLocation("test-bucket", "quarantine/company-documents/2026/12/$documentId/$versionId")

                override fun createUploadTicket(command: CompanyDocumentPresignCommand) =
                    CompanyDocumentUploadTicket("PUT", "https://storage.example.invalid/upload", emptyMap(), command.expiresAt)

                override fun inspectUploadedObject(location: CompanyDocumentStorageLocation) = CompanyDocumentObjectInspection.Missing

                override fun deleteRejectedObjectVersion(
                    location: CompanyDocumentStorageLocation,
                    versionId: CompanyDocumentStorageVersionId,
                ) = false
            }
    }

    private companion object {
        const val IN_PROGRESS = "/api/v1/company-documents/in-progress"
        val JSON: JsonMapper = JsonMapper.builder().build()
    }
}
