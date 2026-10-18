package kr.co.mate.mate_api

import kr.co.mate.mate_api.adapter.input.cli.deployment.CutoverProbeCommand
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.retry.annotation.EnableRetry

@EnableRetry
@SpringBootApplication
class MateApiApplication

/**
 * 고정 배포 검사는 Spring/Flyway/writer를 만들기 전에 별도 process 경로로 분기한다.
 * @param args 일반 앱 인자 또는 고정 probe flag 하나
 */
fun main(args: Array<String>) {
    dispatchApplication(args) { SpringApplication.run(MateApiApplication::class.java, *it) }
}

/**
 * 일반 앱 인자는 그대로 한 번만 넘긴다. probe 형태의 오탈자는 Boot로 fallback하지 않는다.
 * @param args JVM에서 받은 앱 또는 고정 probe 인자
 * @param startApplication 일반 앱일 때만 호출하는 Spring 시작 경계
 */
internal fun dispatchApplication(
    args: Array<String>,
    startApplication: (Array<String>) -> Unit,
) {
    if (CutoverProbeCommand.isProbeInvocation(args)) CutoverProbeCommand.runProcess(args)
    startApplication(args)
}
