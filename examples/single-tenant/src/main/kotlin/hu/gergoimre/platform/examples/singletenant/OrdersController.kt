package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.idempotency.RequiresIdempotencyKey
import io.micrometer.observation.annotation.Observed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.ConcurrentHashMap

/**
 * Demonstrates the Idempotency-Key filter on a write endpoint - see
 * docs/guides/idempotency.md - and the PlatformException error contract - see
 * docs/guides/errors-and-problems.md. A real charge would call out to a payment
 * provider; this one just tracks charges in-memory, to keep the example self-contained.
 */
@RestController
@RequestMapping("/api/v1")
class OrdersController {
    private val charges = ConcurrentHashMap<String, ChargeResponse>()

    @PostMapping("/orders/{id}/charge")
    @HasAuthority("app:orders:charge")
    @RequiresIdempotencyKey
    @Observed(name = "orders.charge", contextualName = "charging-order")
    fun charge(
        @PathVariable id: String,
        @RequestBody request: ChargeRequest,
    ): ChargeResponse {
        if (request.amount <= 0) {
            throw PlatformException(OrderError.INVALID_AMOUNT)
        }
        val response = ChargeResponse(orderId = id, amount = request.amount, status = "CHARGED")
        charges[id] = response
        return response
    }

    @GetMapping("/orders/{id}")
    @HasAuthority("app:orders:charge")
    fun get(
        @PathVariable id: String,
    ): ChargeResponse {
        val charge = charges[id]
        if (charge != null) return charge
        throw PlatformException(OrderError.NOT_FOUND, properties = mapOf("orderId" to id))
    }
}

private const val HTTP_NOT_FOUND = 404
private const val HTTP_UNPROCESSABLE_ENTITY = 422

/** This app's own domain error catalogue - see docs/guides/errors-and-problems.md. */
enum class OrderError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("orders.not_found", HTTP_NOT_FOUND),
    INVALID_AMOUNT("orders.invalid_amount", HTTP_UNPROCESSABLE_ENTITY) {
        override val message = "Charge amount must be positive"
    },
}

data class ChargeRequest(
    val amount: Int,
)

data class ChargeResponse(
    val orderId: String,
    val amount: Int,
    val status: String,
)
