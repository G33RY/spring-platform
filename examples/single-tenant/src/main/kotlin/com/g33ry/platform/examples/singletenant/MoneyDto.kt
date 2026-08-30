package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money

/**
 * The recommended shape for putting a [Money] value on the wire - see
 * docs/guides/money.md. `amount` stays a `String` (never a JSON number - floating-point
 * can't represent every decimal value exactly, e.g. `0.1 + 0.2`) and `currency` is
 * [CurrencyCode] itself, which Jackson serializes as its name with no extra module
 * needed - `platform-core` stays Jackson-free.
 */
data class MoneyDto(
    val amount: String,
    val currency: CurrencyCode,
)

fun Money.toDto(): MoneyDto = MoneyDto(amount.toPlainString(), currency)

fun MoneyDto.toMoney(): Money = Money.of(amount, currency)
