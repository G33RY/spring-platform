package hu.gergoimre.platform.core.money

import java.sql.PreparedStatement
import java.sql.ResultSet

/**
 * Binds [money] as two JDBC parameters: [Money.amount] as a `NUMERIC` at [amountIndex]
 * and the currency's alphabetic code at [currencyIndex]. The amount is bound exactly,
 * with its scale; nothing is rounded.
 */
fun PreparedStatement.setMoney(
    amountIndex: Int,
    currencyIndex: Int,
    money: Money,
) {
    setBigDecimal(amountIndex, money.amount)
    setString(currencyIndex, money.currency.code)
}

/**
 * Reads a [Money] from an amount column and a currency-code column, e.g.
 * `rs.getMoney("total_amount", "total_currency")`.
 *
 * @throws IllegalStateException if either column is SQL `NULL` (use [getMoneyOrNull]
 *   for a nullable amount), or if the currency column holds a code [CurrencyCode] does
 *   not know — stored data is wrong, so this is not reported as a client error.
 */
fun ResultSet.getMoney(
    amountColumn: String,
    currencyColumn: String,
): Money =
    checkNotNull(getMoneyOrNull(amountColumn, currencyColumn)) {
        "Columns $amountColumn and $currencyColumn are NULL; read them with getMoneyOrNull"
    }

/**
 * Reads a [Money] from an amount column whose currency is fixed by the schema rather than
 * stored, e.g. `rs.getMoney("net_huf", CurrencyCode.HUF)`.
 *
 * @throws IllegalStateException if the column is SQL `NULL` (use [getMoneyOrNull]).
 */
fun ResultSet.getMoney(
    amountColumn: String,
    currency: CurrencyCode,
): Money {
    val money = getMoneyOrNull(amountColumn, currency)
    return checkNotNull(money) { "Column $amountColumn is NULL; read it with getMoneyOrNull" }
}

/** Like [getMoney] with a fixed currency, but returns `null` when the column is SQL `NULL`. */
fun ResultSet.getMoneyOrNull(
    amountColumn: String,
    currency: CurrencyCode,
): Money? = getBigDecimal(amountColumn)?.let { Money(it, currency) }

/**
 * Like [getMoney], but returns `null` when both columns are SQL `NULL`.
 *
 * @throws IllegalStateException if exactly one of the two columns is `NULL`, or if the
 *   currency column holds a code [CurrencyCode] does not know.
 */
fun ResultSet.getMoneyOrNull(
    amountColumn: String,
    currencyColumn: String,
): Money? {
    val amount = getBigDecimal(amountColumn)
    val code = getString(currencyColumn)
    if (amount == null && code == null) return null
    checkNotNull(amount) { "Column $amountColumn is NULL but $currencyColumn is $code" }
    checkNotNull(code) { "Column $currencyColumn is NULL but $amountColumn is $amount" }
    val currency = checkNotNull(CurrencyCode.ofOrNull(code)) { "Column $currencyColumn holds unknown currency $code" }
    return Money(amount, currency)
}
