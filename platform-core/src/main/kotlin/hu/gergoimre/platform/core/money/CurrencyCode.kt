package hu.gergoimre.platform.core.money

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_INTERNAL_SERVER_ERROR = 500
private const val DEFAULT_DISPLAY_FRACTION_DIGITS = 2

/**
 * Money-domain error types: [UNKNOWN_CURRENCY] is thrown by [CurrencyCode.of] for a
 * code this enum does not recognise; [NO_MINOR_UNIT] is thrown by
 * [Money.scaledToCurrency] for a currency with no defined minor unit
 * ([CurrencyCode.defaultFractionDigits] is `null`); [DIVISION_BY_ZERO] is thrown by
 * [Money.div] and [Money.ratioTo] for a zero divisor.
 */
enum class MoneyError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    UNKNOWN_CURRENCY("money.unknown_currency", HTTP_BAD_REQUEST),
    NO_MINOR_UNIT("money.no_minor_unit", HTTP_INTERNAL_SERVER_ERROR),
    DIVISION_BY_ZERO("money.division_by_zero", HTTP_INTERNAL_SERVER_ERROR),
}

/** Position of [CurrencyCode.symbol] relative to the amount. */
enum class SymbolPosition { BEFORE, AFTER }

/**
 * The currencies Frankfurter v2 serves exchange rates for, and the only currency source
 * consumers need: this enum carries the metadata, there is no separate table.
 *
 * - [numericCode]: ISO 4217 numeric code; `null` for the non-ISO codes CMD, CNH, GGP, IMP, JEP.
 * - [defaultFractionDigits]: ISO 4217 minor units, used for money scaling; `null` where ISO
 *   defines none (XDR, the precious metals XAG/XAU/XPD/XPT) and for the non-ISO codes.
 * - [displayFractionDigits]: digits to show; [defaultFractionDigits] or 2 when absent,
 *   overridden to 0 for HUF.
 * - [symbolPosition]: [SymbolPosition.AFTER] for currencies issued in European states (euro
 *   area, other EU/EEA states, Balkans, Central, Eastern and Nordic Europe, Russia, Ukraine,
 *   Belarus, Moldova); [SymbolPosition.BEFORE] for everything else, including the UK,
 *   Switzerland and Turkey.
 * - [symbol] and [displayName]: as Frankfurter lists them; the code is the symbol where
 *   Frankfurter has none (CMD).
 */
enum class CurrencyCode(
    val numericCode: Int?,
    val defaultFractionDigits: Int?,
    val displayName: String,
    val symbol: String,
    val symbolPosition: SymbolPosition,
    val displayFractionDigits: Int = defaultFractionDigits ?: DEFAULT_DISPLAY_FRACTION_DIGITS,
) {
    AED(784, 2, "United Arab Emirates Dirham", "د.إ", SymbolPosition.BEFORE),
    AFN(971, 2, "Afghan Afghani", "؋", SymbolPosition.BEFORE),
    ALL(8, 2, "Albanian Lek", "L", SymbolPosition.AFTER),
    AMD(51, 2, "Armenian Dram", "֏", SymbolPosition.BEFORE),
    ANG(532, 2, "Netherlands Antillean Guilder", "ƒ", SymbolPosition.BEFORE),
    AOA(973, 2, "Angolan Kwanza", "Kz", SymbolPosition.BEFORE),
    ARS(32, 2, "Argentine Peso", "\$", SymbolPosition.BEFORE),
    AUD(36, 2, "Australian Dollar", "\$", SymbolPosition.BEFORE),
    AWG(533, 2, "Aruban Florin", "ƒ", SymbolPosition.BEFORE),
    AZN(944, 2, "Azerbaijani Manat", "₼", SymbolPosition.BEFORE),
    BAM(977, 2, "Bosnia and Herzegovina Convertible Mark", "КМ", SymbolPosition.AFTER),
    BBD(52, 2, "Barbadian Dollar", "\$", SymbolPosition.BEFORE),
    BDT(50, 2, "Bangladeshi Taka", "৳", SymbolPosition.BEFORE),
    BHD(48, 3, "Bahraini Dinar", "د.ب", SymbolPosition.BEFORE),
    BIF(108, 0, "Burundian Franc", "Fr", SymbolPosition.BEFORE),
    BMD(60, 2, "Bermudian Dollar", "\$", SymbolPosition.BEFORE),
    BND(96, 2, "Brunei Dollar", "\$", SymbolPosition.BEFORE),
    BOB(68, 2, "Bolivian Boliviano", "Bs.", SymbolPosition.BEFORE),
    BRL(986, 2, "Brazilian Real", "R\$", SymbolPosition.BEFORE),
    BSD(44, 2, "Bahamian Dollar", "\$", SymbolPosition.BEFORE),
    BTN(64, 2, "Bhutanese Ngultrum", "Nu.", SymbolPosition.BEFORE),
    BWP(72, 2, "Botswana Pula", "P", SymbolPosition.BEFORE),
    BYN(933, 2, "Belarusian Ruble", "Br", SymbolPosition.AFTER),
    BZD(84, 2, "Belize Dollar", "\$", SymbolPosition.BEFORE),
    CAD(124, 2, "Canadian Dollar", "\$", SymbolPosition.BEFORE),
    CDF(976, 2, "Congolese Franc", "Fr", SymbolPosition.BEFORE),
    CHF(756, 2, "Swiss Franc", "CHF", SymbolPosition.BEFORE),
    CLP(152, 0, "Chilean Peso", "\$", SymbolPosition.BEFORE),
    CMD(null, null, "COMESA Dollar", "CMD", SymbolPosition.BEFORE),
    CNH(null, null, "Chinese Renminbi Yuan Offshore", "¥", SymbolPosition.BEFORE),
    CNY(156, 2, "Chinese Renminbi Yuan", "¥", SymbolPosition.BEFORE),
    COP(170, 2, "Colombian Peso", "\$", SymbolPosition.BEFORE),
    CRC(188, 2, "Costa Rican Colón", "₡", SymbolPosition.BEFORE),
    CUP(192, 2, "Cuban Peso", "\$", SymbolPosition.BEFORE),
    CVE(132, 2, "Cape Verdean Escudo", "\$", SymbolPosition.BEFORE),
    CZK(203, 2, "Czech Koruna", "Kč", SymbolPosition.AFTER),
    DJF(262, 0, "Djiboutian Franc", "Fdj", SymbolPosition.BEFORE),
    DKK(208, 2, "Danish Krone", "kr.", SymbolPosition.AFTER),
    DOP(214, 2, "Dominican Peso", "\$", SymbolPosition.BEFORE),
    DZD(12, 2, "Algerian Dinar", "د.ج", SymbolPosition.BEFORE),
    EGP(818, 2, "Egyptian Pound", "ج.م", SymbolPosition.BEFORE),
    ERN(232, 2, "Eritrean Nakfa", "Nfk", SymbolPosition.BEFORE),
    ETB(230, 2, "Ethiopian Birr", "Br", SymbolPosition.BEFORE),
    EUR(978, 2, "Euro", "€", SymbolPosition.AFTER),
    FJD(242, 2, "Fijian Dollar", "\$", SymbolPosition.BEFORE),
    FKP(238, 2, "Falkland Pound", "£", SymbolPosition.BEFORE),
    GBP(826, 2, "British Pound", "£", SymbolPosition.BEFORE),
    GEL(981, 2, "Georgian Lari", "₾", SymbolPosition.BEFORE),
    GGP(null, null, "Guernsey Pound", "£", SymbolPosition.BEFORE),
    GHS(936, 2, "Ghanaian Cedi", "₵", SymbolPosition.BEFORE),
    GIP(292, 2, "Gibraltar Pound", "£", SymbolPosition.BEFORE),
    GMD(270, 2, "Gambian Dalasi", "D", SymbolPosition.BEFORE),
    GNF(324, 0, "Guinean Franc", "Fr", SymbolPosition.BEFORE),
    GTQ(320, 2, "Guatemalan Quetzal", "Q", SymbolPosition.BEFORE),
    GYD(328, 2, "Guyanese Dollar", "\$", SymbolPosition.BEFORE),
    HKD(344, 2, "Hong Kong Dollar", "\$", SymbolPosition.BEFORE),
    HNL(340, 2, "Honduran Lempira", "L", SymbolPosition.BEFORE),
    HTG(332, 2, "Haitian Gourde", "G", SymbolPosition.BEFORE),
    HUF(348, 2, "Hungarian Forint", "Ft", SymbolPosition.AFTER, displayFractionDigits = 0),
    IDR(360, 2, "Indonesian Rupiah", "Rp", SymbolPosition.BEFORE),
    ILS(376, 2, "Israeli New Shekel", "₪", SymbolPosition.BEFORE),
    IMP(null, null, "Isle of Man Pound", "£", SymbolPosition.BEFORE),
    INR(356, 2, "Indian Rupee", "₹", SymbolPosition.BEFORE),
    IQD(368, 3, "Iraqi Dinar", "ع.د", SymbolPosition.BEFORE),
    IRR(364, 2, "Iranian Rial", "﷼", SymbolPosition.BEFORE),
    ISK(352, 0, "Icelandic Króna", "kr.", SymbolPosition.AFTER),
    JEP(null, null, "Jersey Pound", "£", SymbolPosition.BEFORE),
    JMD(388, 2, "Jamaican Dollar", "\$", SymbolPosition.BEFORE),
    JOD(400, 3, "Jordanian Dinar", "د.ا", SymbolPosition.BEFORE),
    JPY(392, 0, "Japanese Yen", "¥", SymbolPosition.BEFORE),
    KES(404, 2, "Kenyan Shilling", "KSh", SymbolPosition.BEFORE),
    KGS(417, 2, "Kyrgyzstani Som", "som", SymbolPosition.BEFORE),
    KHR(116, 2, "Cambodian Riel", "៛", SymbolPosition.BEFORE),
    KMF(174, 0, "Comorian Franc", "Fr", SymbolPosition.BEFORE),
    KPW(408, 2, "North Korean Won", "₩", SymbolPosition.BEFORE),
    KRW(410, 0, "South Korean Won", "₩", SymbolPosition.BEFORE),
    KWD(414, 3, "Kuwaiti Dinar", "د.ك", SymbolPosition.BEFORE),
    KYD(136, 2, "Cayman Islands Dollar", "\$", SymbolPosition.BEFORE),
    KZT(398, 2, "Kazakhstani Tenge", "₸", SymbolPosition.BEFORE),
    LAK(418, 2, "Lao Kip", "₭", SymbolPosition.BEFORE),
    LBP(422, 2, "Lebanese Pound", "ل.ل", SymbolPosition.BEFORE),
    LKR(144, 2, "Sri Lankan Rupee", "₨", SymbolPosition.BEFORE),
    LRD(430, 2, "Liberian Dollar", "\$", SymbolPosition.BEFORE),
    LSL(426, 2, "Lesotho Loti", "L", SymbolPosition.BEFORE),
    LYD(434, 3, "Libyan Dinar", "ل.د", SymbolPosition.BEFORE),
    MAD(504, 2, "Moroccan Dirham", "د.م.", SymbolPosition.BEFORE),
    MDL(498, 2, "Moldovan Leu", "L", SymbolPosition.AFTER),
    MGA(969, 2, "Malagasy Ariary", "Ar", SymbolPosition.BEFORE),
    MKD(807, 2, "Macedonian Denar", "ден", SymbolPosition.AFTER),
    MMK(104, 2, "Myanmar Kyat", "K", SymbolPosition.BEFORE),
    MNT(496, 2, "Mongolian Tögrög", "₮", SymbolPosition.BEFORE),
    MOP(446, 2, "Macanese Pataca", "P", SymbolPosition.BEFORE),
    MRU(929, 2, "Mauritanian Ouguiya", "UM", SymbolPosition.BEFORE),
    MUR(480, 2, "Mauritian Rupee", "₨", SymbolPosition.BEFORE),
    MVR(462, 2, "Maldivian Rufiyaa", "MVR", SymbolPosition.BEFORE),
    MWK(454, 2, "Malawian Kwacha", "MK", SymbolPosition.BEFORE),
    MXN(484, 2, "Mexican Peso", "\$", SymbolPosition.BEFORE),
    MYR(458, 2, "Malaysian Ringgit", "RM", SymbolPosition.BEFORE),
    MZN(943, 2, "Mozambican Metical", "MTn", SymbolPosition.BEFORE),
    NAD(516, 2, "Namibian Dollar", "\$", SymbolPosition.BEFORE),
    NGN(566, 2, "Nigerian Naira", "₦", SymbolPosition.BEFORE),
    NIO(558, 2, "Nicaraguan Córdoba", "C\$", SymbolPosition.BEFORE),
    NOK(578, 2, "Norwegian Krone", "kr", SymbolPosition.AFTER),
    NPR(524, 2, "Nepalese Rupee", "Rs.", SymbolPosition.BEFORE),
    NZD(554, 2, "New Zealand Dollar", "\$", SymbolPosition.BEFORE),
    OMR(512, 3, "Omani Rial", "ر.ع.", SymbolPosition.BEFORE),
    PAB(590, 2, "Panamanian Balboa", "B/.", SymbolPosition.BEFORE),
    PEN(604, 2, "Peruvian Sol", "S/", SymbolPosition.BEFORE),
    PGK(598, 2, "Papua New Guinean Kina", "K", SymbolPosition.BEFORE),
    PHP(608, 2, "Philippine Peso", "₱", SymbolPosition.BEFORE),
    PKR(586, 2, "Pakistani Rupee", "₨", SymbolPosition.BEFORE),
    PLN(985, 2, "Polish Złoty", "zł", SymbolPosition.AFTER),
    PYG(600, 0, "Paraguayan Guaraní", "₲", SymbolPosition.BEFORE),
    QAR(634, 2, "Qatari Riyal", "ر.ق", SymbolPosition.BEFORE),
    RON(946, 2, "Romanian Leu", "Lei", SymbolPosition.AFTER),
    RSD(941, 2, "Serbian Dinar", "RSD", SymbolPosition.AFTER),
    RUB(643, 2, "Russian Ruble", "₽", SymbolPosition.AFTER),
    RWF(646, 0, "Rwandan Franc", "FRw", SymbolPosition.BEFORE),
    SAR(682, 2, "Saudi Riyal", "ر.س", SymbolPosition.BEFORE),
    SBD(90, 2, "Solomon Islands Dollar", "\$", SymbolPosition.BEFORE),
    SCR(690, 2, "Seychellois Rupee", "₨", SymbolPosition.BEFORE),
    SDG(938, 2, "Sudanese Pound", "£", SymbolPosition.BEFORE),
    SEK(752, 2, "Swedish Krona", "kr", SymbolPosition.AFTER),
    SGD(702, 2, "Singapore Dollar", "\$", SymbolPosition.BEFORE),
    SHP(654, 2, "Saint Helenian Pound", "£", SymbolPosition.BEFORE),
    SLE(925, 2, "New Leone", "Le", SymbolPosition.BEFORE),
    SOS(706, 2, "Somali Shilling", "Sh", SymbolPosition.BEFORE),
    SRD(968, 2, "Surinamese Dollar", "\$", SymbolPosition.BEFORE),
    SSP(728, 2, "South Sudanese Pound", "£", SymbolPosition.BEFORE),
    STN(930, 2, "São Tomé and Príncipe Second Dobra", "Db", SymbolPosition.BEFORE),
    SVC(222, 2, "Salvadoran Colón", "₡", SymbolPosition.BEFORE),
    SYP(760, 2, "Syrian Pound", "£S", SymbolPosition.BEFORE),
    SZL(748, 2, "Swazi Lilangeni", "E", SymbolPosition.BEFORE),
    THB(764, 2, "Thai Baht", "฿", SymbolPosition.BEFORE),
    TJS(972, 2, "Tajikistani Somoni", "ЅМ", SymbolPosition.BEFORE),
    TMT(934, 2, "Turkmenistani Manat", "m", SymbolPosition.BEFORE),
    TND(788, 3, "Tunisian Dinar", "د.ت", SymbolPosition.BEFORE),
    TOP(776, 2, "Tongan Paʻanga", "T\$", SymbolPosition.BEFORE),
    TRY(949, 2, "Turkish Lira", "₺", SymbolPosition.BEFORE),
    TTD(780, 2, "Trinidad and Tobago Dollar", "\$", SymbolPosition.BEFORE),
    TWD(901, 2, "New Taiwan Dollar", "\$", SymbolPosition.BEFORE),
    TZS(834, 2, "Tanzanian Shilling", "Sh", SymbolPosition.BEFORE),
    UAH(980, 2, "Ukrainian Hryvnia", "₴", SymbolPosition.AFTER),
    UGX(800, 0, "Ugandan Shilling", "USh", SymbolPosition.BEFORE),
    USD(840, 2, "United States Dollar", "\$", SymbolPosition.BEFORE),
    UYU(858, 2, "Uruguayan Peso", "\$U", SymbolPosition.BEFORE),
    UZS(860, 2, "Uzbekistan Som", "so'm", SymbolPosition.BEFORE),
    VES(928, 2, "Venezuelan Bolívar Soberano", "Bs", SymbolPosition.BEFORE),
    VND(704, 0, "Vietnamese Đồng", "₫", SymbolPosition.BEFORE),
    VUV(548, 0, "Vanuatu Vatu", "Vt", SymbolPosition.BEFORE),
    WST(882, 2, "Samoan Tala", "T", SymbolPosition.BEFORE),
    XAF(950, 0, "Central African CFA Franc", "CFA", SymbolPosition.BEFORE),
    XAG(961, null, "Silver (Troy Ounce)", "oz t", SymbolPosition.BEFORE),
    XAU(959, null, "Gold (Troy Ounce)", "oz t", SymbolPosition.BEFORE),
    XCD(951, 2, "East Caribbean Dollar", "\$", SymbolPosition.BEFORE),
    XCG(532, 2, "Caribbean Guilder", "Cg", SymbolPosition.BEFORE),
    XDR(960, null, "Special Drawing Rights", "SDR", SymbolPosition.BEFORE),
    XOF(952, 0, "West African CFA Franc", "Fr", SymbolPosition.BEFORE),
    XPD(964, null, "Palladium", "oz t", SymbolPosition.BEFORE),
    XPF(953, 0, "CFP Franc", "₣", SymbolPosition.BEFORE),
    XPT(962, null, "Platinum", "oz t", SymbolPosition.BEFORE),
    YER(886, 2, "Yemeni Rial", "﷼", SymbolPosition.BEFORE),
    ZAR(710, 2, "South African Rand", "R", SymbolPosition.BEFORE),
    ZMW(967, 2, "Zambian Kwacha", "K", SymbolPosition.BEFORE),
    ZWG(924, 2, "Zimbabwe Gold", "ZiG", SymbolPosition.BEFORE),
    ;

    /** The alphabetic code, identical to [name]. */
    val code: String get() = name

    /** Whether this currency has a defined minor unit ([defaultFractionDigits] is non-null). */
    val hasMinorUnit: Boolean get() = defaultFractionDigits != null

    companion object {
        private val byCode: Map<String, CurrencyCode> = entries.associateBy { it.code }

        /**
         * Resolves an alphabetic currency code, e.g. `"EUR"`.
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
