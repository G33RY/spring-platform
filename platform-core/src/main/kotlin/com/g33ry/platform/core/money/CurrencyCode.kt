package com.g33ry.platform.core.money

import com.g33ry.platform.core.error.ErrorType
import com.g33ry.platform.core.error.PlatformException
import java.util.Currency

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_INTERNAL_SERVER_ERROR = 500

/**
 * Money-domain error types: [UNKNOWN_CURRENCY] is thrown by [CurrencyCode.of] for a
 * code this enum does not recognise; [NO_MINOR_UNIT] is thrown by
 * [Money.scaledToCurrency] for a currency with no defined minor unit
 * ([CurrencyCode.defaultFractionDigits] is `null`).
 */
enum class MoneyError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    UNKNOWN_CURRENCY("money.unknown_currency", HTTP_BAD_REQUEST),
    NO_MINOR_UNIT("money.no_minor_unit", HTTP_INTERNAL_SERVER_ERROR),
}

/**
 * Every ISO 4217 currency code active as of 2026-08-30 — 171 constants. Excludes the
 * four precious-metal codes (XAU/XAG/XPT/XPD), the testing code XTS, and the
 * no-currency placeholder XXX; includes the IMF/bond-market/clearing "fund" codes
 * (XDR, CHE, CHW, CLF, COU, MXV, USN, UYI, XAD, XBA–XBD, XSU, XUA, BOV) because they
 * are still active entries in ISO 4217's own list and excluding them would require
 * hand-picking rather than deriving the list mechanically. `UYW` (Uruguayan Unidad
 * Previsional) is the one currently-active ISO 4217 code deliberately left out: the
 * JDK's own `java.util.Currency` has no instance for it, so [toJavaCurrency] could not
 * be implemented for it.
 *
 * Source: ISO 4217 "List One" (current currency & funds), the SIX Group maintenance
 * agency's official table, cross-checked row-by-row (see the PR description for the
 * verification method) against `java.util.Currency.getAvailableCurrencies()`.
 * `numericCode`/`defaultFractionDigits`/`displayName` come from `java.util.Currency`
 * for the corresponding code, not retyped by hand — a currency without a defined minor
 * unit (the JDK reports `-1`; e.g. `XDR`) carries `defaultFractionDigits == null` here.
 */
enum class CurrencyCode(
    val numericCode: Int,
    val defaultFractionDigits: Int?,
    val displayName: String,
) {
    AED(784, 2, "United Arab Emirates Dirham"),
    AFN(971, 2, "Afghan Afghani"),
    ALL(8, 2, "Albanian Lek"),
    AMD(51, 2, "Armenian Dram"),
    AOA(973, 2, "Angolan Kwanza"),
    ARS(32, 2, "Argentine Peso"),
    AUD(36, 2, "Australian Dollar"),
    AWG(533, 2, "Aruban Florin"),
    AZN(944, 2, "Azerbaijani Manat"),
    BAM(977, 2, "Bosnia-Herzegovina Convertible Mark"),
    BBD(52, 2, "Barbadian Dollar"),
    BDT(50, 2, "Bangladeshi Taka"),
    BHD(48, 3, "Bahraini Dinar"),
    BIF(108, 0, "Burundian Franc"),
    BMD(60, 2, "Bermudan Dollar"),
    BND(96, 2, "Brunei Dollar"),
    BOB(68, 2, "Bolivian Boliviano"),
    BOV(984, 2, "Bolivian Mvdol"),
    BRL(986, 2, "Brazilian Real"),
    BSD(44, 2, "Bahamian Dollar"),
    BTN(64, 2, "Bhutanese Ngultrum"),
    BWP(72, 2, "Botswanan Pula"),
    BYN(933, 2, "Belarusian Ruble"),
    BZD(84, 2, "Belize Dollar"),
    CAD(124, 2, "Canadian Dollar"),
    CDF(976, 2, "Congolese Franc"),
    CHE(947, 2, "WIR Euro"),
    CHF(756, 2, "Swiss Franc"),
    CHW(948, 2, "WIR Franc"),
    CLF(990, 4, "Chilean Unit of Account (UF)"),
    CLP(152, 0, "Chilean Peso"),
    CNY(156, 2, "Chinese Yuan"),
    COP(170, 2, "Colombian Peso"),
    COU(970, 2, "Colombian Real Value Unit"),
    CRC(188, 2, "Costa Rican Colón"),
    CUP(192, 2, "Cuban Peso"),
    CVE(132, 2, "Cape Verdean Escudo"),
    CZK(203, 2, "Czech Koruna"),
    DJF(262, 0, "Djiboutian Franc"),
    DKK(208, 2, "Danish Krone"),
    DOP(214, 2, "Dominican Peso"),
    DZD(12, 2, "Algerian Dinar"),
    EGP(818, 2, "Egyptian Pound"),
    ERN(232, 2, "Eritrean Nakfa"),
    ETB(230, 2, "Ethiopian Birr"),
    EUR(978, 2, "Euro"),
    FJD(242, 2, "Fijian Dollar"),
    FKP(238, 2, "Falkland Islands Pound"),
    GBP(826, 2, "British Pound"),
    GEL(981, 2, "Georgian Lari"),
    GHS(936, 2, "Ghanaian Cedi"),
    GIP(292, 2, "Gibraltar Pound"),
    GMD(270, 2, "Gambian Dalasi"),
    GNF(324, 0, "Guinean Franc"),
    GTQ(320, 2, "Guatemalan Quetzal"),
    GYD(328, 2, "Guyanaese Dollar"),
    HKD(344, 2, "Hong Kong Dollar"),
    HNL(340, 2, "Honduran Lempira"),
    HTG(332, 2, "Haitian Gourde"),
    HUF(348, 2, "Hungarian Forint"),
    IDR(360, 2, "Indonesian Rupiah"),
    ILS(376, 2, "Israeli New Shekel"),
    INR(356, 2, "Indian Rupee"),
    IQD(368, 3, "Iraqi Dinar"),
    IRR(364, 2, "Iranian Rial"),
    ISK(352, 0, "Icelandic Króna"),
    JMD(388, 2, "Jamaican Dollar"),
    JOD(400, 3, "Jordanian Dinar"),
    JPY(392, 0, "Japanese Yen"),
    KES(404, 2, "Kenyan Shilling"),
    KGS(417, 2, "Kyrgystani Som"),
    KHR(116, 2, "Cambodian Riel"),
    KMF(174, 0, "Comorian Franc"),
    KPW(408, 2, "North Korean Won"),
    KRW(410, 0, "South Korean Won"),
    KWD(414, 3, "Kuwaiti Dinar"),
    KYD(136, 2, "Cayman Islands Dollar"),
    KZT(398, 2, "Kazakhstani Tenge"),
    LAK(418, 2, "Laotian Kip"),
    LBP(422, 2, "Lebanese Pound"),
    LKR(144, 2, "Sri Lankan Rupee"),
    LRD(430, 2, "Liberian Dollar"),
    LSL(426, 2, "Lesotho Loti"),
    LYD(434, 3, "Libyan Dinar"),
    MAD(504, 2, "Moroccan Dirham"),
    MDL(498, 2, "Moldovan Leu"),
    MGA(969, 2, "Malagasy Ariary"),
    MKD(807, 2, "Macedonian Denar"),
    MMK(104, 2, "Myanmar Kyat"),
    MNT(496, 2, "Mongolian Tugrik"),
    MOP(446, 2, "Macanese Pataca"),
    MRU(929, 2, "Mauritanian Ouguiya"),
    MUR(480, 2, "Mauritian Rupee"),
    MVR(462, 2, "Maldivian Rufiyaa"),
    MWK(454, 2, "Malawian Kwacha"),
    MXN(484, 2, "Mexican Peso"),
    MXV(979, 2, "Mexican Investment Unit"),
    MYR(458, 2, "Malaysian Ringgit"),
    MZN(943, 2, "Mozambican Metical"),
    NAD(516, 2, "Namibian Dollar"),
    NGN(566, 2, "Nigerian Naira"),
    NIO(558, 2, "Nicaraguan Córdoba"),
    NOK(578, 2, "Norwegian Krone"),
    NPR(524, 2, "Nepalese Rupee"),
    NZD(554, 2, "New Zealand Dollar"),
    OMR(512, 3, "Omani Rial"),
    PAB(590, 2, "Panamanian Balboa"),
    PEN(604, 2, "Peruvian Sol"),
    PGK(598, 2, "Papua New Guinean Kina"),
    PHP(608, 2, "Philippine Peso"),
    PKR(586, 2, "Pakistani Rupee"),
    PLN(985, 2, "Polish Zloty"),
    PYG(600, 0, "Paraguayan Guarani"),
    QAR(634, 2, "Qatari Riyal"),
    RON(946, 2, "Romanian Leu"),
    RSD(941, 2, "Serbian Dinar"),
    RUB(643, 2, "Russian Ruble"),
    RWF(646, 0, "Rwandan Franc"),
    SAR(682, 2, "Saudi Riyal"),
    SBD(90, 2, "Solomon Islands Dollar"),
    SCR(690, 2, "Seychellois Rupee"),
    SDG(938, 2, "Sudanese Pound"),
    SEK(752, 2, "Swedish Krona"),
    SGD(702, 2, "Singapore Dollar"),
    SHP(654, 2, "St. Helena Pound"),
    SLE(925, 2, "Sierra Leonean Leone"),
    SOS(706, 2, "Somali Shilling"),
    SRD(968, 2, "Surinamese Dollar"),
    SSP(728, 2, "South Sudanese Pound"),
    STN(930, 2, "São Tomé & Príncipe Dobra"),
    SVC(222, 2, "Salvadoran Colón"),
    SYP(760, 2, "Syrian Pound"),
    SZL(748, 2, "Swazi Lilangeni"),
    THB(764, 2, "Thai Baht"),
    TJS(972, 2, "Tajikistani Somoni"),
    TMT(934, 2, "Turkmenistani Manat"),
    TND(788, 3, "Tunisian Dinar"),
    TOP(776, 2, "Tongan Paʻanga"),
    TRY(949, 2, "Turkish Lira"),
    TTD(780, 2, "Trinidad & Tobago Dollar"),
    TWD(901, 2, "New Taiwan Dollar"),
    TZS(834, 2, "Tanzanian Shilling"),
    UAH(980, 2, "Ukrainian Hryvnia"),
    UGX(800, 0, "Ugandan Shilling"),
    USD(840, 2, "US Dollar"),
    USN(997, 2, "US Dollar (Next day)"),
    UYI(940, 0, "Uruguayan Peso (Indexed Units)"),
    UYU(858, 2, "Uruguayan Peso"),
    UZS(860, 2, "Uzbekistani Som"),
    VED(926, 2, "Bolívar Soberano"),
    VES(928, 2, "Venezuelan Bolívar"),
    VND(704, 0, "Vietnamese Dong"),
    VUV(548, 0, "Vanuatu Vatu"),
    WST(882, 2, "Samoan Tala"),
    XAD(396, 2, "Arab Accounting Dinar"),
    XAF(950, 0, "Central African CFA Franc"),
    XBA(955, null, "European Composite Unit"),
    XBB(956, null, "European Monetary Unit"),
    XBC(957, null, "European Unit of Account (XBC)"),
    XBD(958, null, "European Unit of Account (XBD)"),
    XCD(951, 2, "East Caribbean Dollar"),
    XCG(532, 2, "Caribbean guilder"),
    XDR(960, null, "Special Drawing Rights"),
    XOF(952, 0, "West African CFA Franc"),
    XPF(953, 0, "CFP Franc"),
    XSU(994, null, "Sucre"),
    XUA(965, null, "ADB Unit of Account"),
    YER(886, 2, "Yemeni Rial"),
    ZAR(710, 2, "South African Rand"),
    ZMW(967, 2, "Zambian Kwacha"),
    ZWG(924, 2, "Zimbabwean Gold"),
    ;

    /** The alphabetic ISO 4217 code — identical to [name]. */
    val code: String get() = name

    /** Whether this currency has a defined minor unit ([defaultFractionDigits] is non-null). */
    val hasMinorUnit: Boolean get() = defaultFractionDigits != null

    /** The JDK's own currency type for this code, e.g. for use with [java.text.NumberFormat]. */
    fun toJavaCurrency(): Currency = Currency.getInstance(code)

    companion object {
        private val byCode: Map<String, CurrencyCode> = entries.associateBy { it.code }

        /**
         * Resolves an ISO 4217 alphabetic code, e.g. `"EUR"`.
         *
         * @throws PlatformException with [MoneyError.UNKNOWN_CURRENCY] if [code] is not a
         *   currency this enum recognises — never [IllegalArgumentException], so an
         *   unrecognised code from a request body renders as a proper problem response.
         */
        fun of(code: String): CurrencyCode =
            ofOrNull(code) ?: throw PlatformException(
                MoneyError.UNKNOWN_CURRENCY,
                message = "Unknown currency: $code",
                properties = mapOf("invalidCurrency" to code),
            )

        /** Same as [of], but returns `null` instead of throwing for an unrecognised [code]. */
        fun ofOrNull(code: String): CurrencyCode? = byCode[code]
    }
}
