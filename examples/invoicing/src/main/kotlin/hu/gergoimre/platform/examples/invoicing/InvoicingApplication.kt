package hu.gergoimre.platform.examples.invoicing

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

/**
 * A small invoicing service built only on the published spring-platform artifacts. Every
 * file shows one library feature in the shape a real project uses it; see README.md.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
class InvoicingApplication

fun main(args: Array<String>) {
    runApplication<InvoicingApplication>(*args)
}
