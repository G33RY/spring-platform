package hu.gergoimre.platform.examples.singletenant

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class SingleTenantApplication

@Suppress("SpreadOperator") // the standard Spring Boot Kotlin runApplication idiom
fun main(args: Array<String>) {
    runApplication<SingleTenantApplication>(*args)
}
