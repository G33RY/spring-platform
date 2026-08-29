package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.security.authz.HasAuthority
import com.g33ry.platform.web.idempotency.RequiresIdempotencyKey
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Demonstrates the Idempotency-Key filter on a write endpoint - see
 * docs/guides/idempotency.md. A real charge would call out to a payment provider; this
 * one just echoes the amount back, in-memory, to keep the example self-contained.
 */
@RestController
@RequestMapping("/api/v1")
class OrdersController {
    @PostMapping("/orders/{id}/charge")
    @HasAuthority("app:orders:charge")
    @RequiresIdempotencyKey
    fun charge(
        @PathVariable id: String,
        @RequestBody request: ChargeRequest,
    ): ChargeResponse = ChargeResponse(orderId = id, amount = request.amount, status = "CHARGED")
}

data class ChargeRequest(
    val amount: Int,
)

data class ChargeResponse(
    val orderId: String,
    val amount: Int,
    val status: String,
)
