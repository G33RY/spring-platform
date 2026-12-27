package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money

/**
 * The recommended shape for putting a [Money] value on the wire - see
 * docs/guides/money.md. Mapping each DTO explicitly keeps the JSON in this type's hands:
 * no global serializer decides it, so it can't change under JSON you have stored or
 * hashed. `amount` stays a `String` (never a JSON number - floating-point can't represent
 * every decimal value exactly, e.g. `0.1 + 0.2`) and `currency` is [CurrencyCode] itself,
 * which Jackson writes as its code with no extra module.
 */
data class MoneyDto(
    val amount: String,
    val currency: CurrencyCode,
)

fun Money.toDto(): MoneyDto = MoneyDto(amount.toPlainString(), currency)

fun MoneyDto.toMoney(): Money = Money.of(amount, currency)
