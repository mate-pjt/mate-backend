package kr.co.mate.mate_api

import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.retry.annotation.EnableRetry

@EnableRetry
@SpringBootApplication
class MateApiApplication

fun main(args: Array<String>) {
    SpringApplication.run(MateApiApplication::class.java, *args)
}
