package kr.co.mate.mate_api.adapter.input.web.docs

import io.swagger.v3.oas.annotations.Hidden
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Profile
import org.springframework.core.io.ClassPathResource
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** 테스트 서버에서 검수한 앱 명세를 제공한다. 실행 가능한 API 목록에는 포함하지 않는다. */
@Hidden
@Profile("dev & !prod")
@ConditionalOnProperty(
    prefix = "springdoc",
    name = ["swagger-ui.enabled", "api-docs.enabled"],
    havingValue = "true",
    matchIfMissing = true,
)
@RestController
class AppReferenceController {
    @GetMapping("/swagger-ui/app-reference.html", produces = [MediaType.TEXT_HTML_VALUE])
    fun reference(): ResponseEntity<ClassPathResource> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noCache())
            .body(ClassPathResource("swagger-readonly/app-reference.html"))
}
