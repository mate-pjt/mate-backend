package kr.co.mate.mate_api.adapter.input.web.docs

import io.swagger.v3.oas.annotations.Hidden
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.core.io.ClassPathResource
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** 테스트 서버의 기존 사용자·관리자 경계에서 각 독자용 문서만 제공한다. */
@Hidden
@Profile("dev & !prod")
@ConditionalOnProperty(
    prefix = "springdoc",
    name = ["swagger-ui.enabled", "api-docs.enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
@RestController
class AppReferenceController(
    private val internalApi: InternalApiProperties,
) {
    private val htmlContentType = MediaType("text", "html", Charsets.UTF_8)
    private val appContract by lazy { resource("swagger-readonly/app.json") }
    private val adminContract by lazy { resource("swagger-readonly/admin.json") }
    private val template by lazy {
        val webjar = "META-INF/resources/webjars/swagger-ui/5.32.2"
        resource("swagger-readonly/reader.html")
            .replace("@@SWAGGER_CSS@@", resource("$webjar/swagger-ui.css"))
            .replace("@@MATE_CSS@@", resource("swagger-readonly/readability.css"))
            .replace("@@SWAGGER_JS@@", resource("$webjar/swagger-ui-bundle.js"))
    }
    private val appPage by lazy { template.replace("@@SPEC@@", appContract) }
    private val adminPage by lazy { template.replace("@@SPEC@@", adminContract) }

    @GetMapping("/swagger-ui/app-reference.html", "/swagger-ui/index.html", produces = [MediaType.TEXT_HTML_VALUE])
    fun reference(): ResponseEntity<String> = document(appPage, htmlContentType)

    @GetMapping("/v3/api-docs", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun contract(): ResponseEntity<String> = document(appContract, MediaType.APPLICATION_JSON)

    @GetMapping("/api/v1/admin/swagger/index.html", produces = [MediaType.TEXT_HTML_VALUE])
    fun adminReference(): ResponseEntity<String> = adminDocument(htmlContentType) { adminPage }

    @GetMapping("/api/v1/admin/swagger/openapi.json", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun adminContract(): ResponseEntity<String> = adminDocument(MediaType.APPLICATION_JSON) { adminContract }

    // 내부 인증이 선택 사항인 개발 환경에서는 관리자 문서도 제공하지 않는다.
    private fun adminDocument(
        type: MediaType,
        body: () -> String,
    ): ResponseEntity<String> =
        if (internalApi.ingestionToken.isBlank()) ResponseEntity.notFound().build() else document(body(), type)

    private fun document(
        content: String,
        type: MediaType,
    ): ResponseEntity<String> =
        ResponseEntity
            .ok()
            .contentType(type)
            .cacheControl(CacheControl.noStore())
            .body(content)

    private fun resource(path: String): String = ClassPathResource(path).inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
}
