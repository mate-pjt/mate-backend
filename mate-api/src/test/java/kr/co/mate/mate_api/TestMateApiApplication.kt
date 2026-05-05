package kr.co.mate.mate_api

import org.springframework.boot.fromApplication
import org.springframework.boot.with

fun main(args: Array<String>) {
    fromApplication<MateApiApplication>().with(TestcontainersConfiguration::class).run(*args)
}
