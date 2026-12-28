// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

/**
 * Close phonetic/lexical search term paired with its normalized distance [score] (`0.0` = exact).
 */
data class ScoredSearchTerm(
    val term: String,
    val score: Double
)

/**
 * Pre-indexed alphabetic vocabulary used to expand voice and typed queries into close phonetic
 * and lexical matches without extra database round-trips.
 */
class FuzzySearchVocabulary internal constructor(
    internal val terms: List<String>,
    internal val compactTerms: Set<String>,
    internal val compactWords: Set<String>
) {
    companion object {
        fun fromCommonNames(distinctCommonNames: Iterable<String>): FuzzySearchVocabulary {
            val builder = VocabularyBuilder()
            for (catalogName in VoiceSearchNormalizer.CATALOG_VOCABULARY_NAMES) {
                builder.addTerm(catalogName)
            }
            for (info in ConstellationData.CONSTELLATIONS) {
                if (info.genitive.isNotEmpty()) builder.addTerm(info.genitive)
                builder.addTerm(info.name)
            }
            for (planet in VoiceSearchNormalizer.SOLAR_SYSTEM_NAMES) {
                builder.addTerm(planet)
            }
            for (raw in distinctCommonNames) {
                builder.addCommonNameField(raw)
            }
            return builder.build()
        }

        fun fromObjects(objects: Iterable<CatalogObject>): FuzzySearchVocabulary {
            val builder = VocabularyBuilder()
            val constellationGenitives = VoiceSearchNormalizer.constellationGenitiveByCodeOrName
            for (obj in objects) {
                VoiceSearchNormalizer.CATALOG_DISPLAY_NAME_BY_LABEL[obj.catalogLabel]?.let {
                    builder.addTerm(it)
                }
                if (!obj.commonName.isNullOrBlank() && !obj.isFakeCommonName) {
                    builder.addCommonNameField(obj.commonName)
                }
                obj.constellation?.takeIf { it.isNotBlank() }?.let { con ->
                    builder.addTerm(con)
                    constellationGenitives[VoiceSearchNormalizer.stripAccents(con)
                        .lowercase()]?.let {
                        builder.addTerm(it)
                    }
                }
                if (obj.catalogLabel == "Str") {
                    for (word in obj.catalogEntry.split(' ')) {
                        if (word.length >= 3 && word.none { it.isDigit() }) {
                            builder.addTerm(word)
                        }
                    }
                } else if (obj.catalogLabel in CatalogDatabase.DYNAMIC_CATALOG_LABELS) {
                    builder.addCommonNameField(obj.displayName)
                }
            }
            return builder.build()
        }
    }

    private class VocabularyBuilder {
        private val exactMap = LinkedHashMap<String, String>()
        private val compactTerms = HashSet<String>()
        private val compactWords = HashSet<String>()

        fun addTerm(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || VoiceSearchNormalizer.isNonRealName(trimmed)) return
            val ca = VoiceSearchNormalizer.compactAlpha(trimmed)
            if (ca.length < 3) return
            val lower = trimmed.lowercase()
            if (lower !in exactMap) {
                exactMap[lower] = trimmed
            }
            compactTerms.add(ca)
            for (w in trimmed.split(' ')) {
                val cw = VoiceSearchNormalizer.compactAlpha(w.removeSuffix("'s"))
                if (cw.length >= 3) {
                    compactWords.add(cw)
                }
            }
        }

        fun addCommonNameField(raw: String) {
            for (part in raw.split(VoiceSearchNormalizer.ALIAS_SPLIT_REGEX)) {
                val p = part.trim()
                if (p.isEmpty() || VoiceSearchNormalizer.isNonRealName(p)) continue
                addTerm(p)
                val words = p.split(' ').filter { it.isNotEmpty() }
                if (words.size >= 2) {
                    val head = words[0].removeSuffix("'s")
                    if (VoiceSearchNormalizer.compactAlpha(head).length >= 4 &&
                        head.lowercase() !in VoiceSearchNormalizer.HEAD_WORD_STOPWORDS &&
                        !VoiceSearchNormalizer.isNonRealName(head)
                    ) {
                        addTerm(head)
                    }
                }
            }
        }

        fun build(): FuzzySearchVocabulary = FuzzySearchVocabulary(
            terms = exactMap.values.toList(),
            compactTerms = compactTerms,
            compactWords = compactWords
        )
    }
}

/**
 * Offline spoken-astronomy query normalizer, scoped speech-bias phrase builder, and dual
 * phonetic + lexical close-match scorer.
 *
 * Used strictly by search inputs so free-form dictation (observation notes, list names) stays untouched.
 */
object VoiceSearchNormalizer {
    private const val MAX_CONTEXT_BIAS_PHRASES = 15
    private const val EXACT_PREFIX_MAX_SCORE = 0.25
    private const val OPEN_FUZZY_MAX_SCORE = 0.46
    private const val NEAR_EXACT_SCORE_LIMIT = 0.14
    private const val MAX_SCORE_GAP_FROM_BEST = 0.12
    private const val MAX_EXPANDED_TERMS = 3

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val THOUSANDS_COMMA_REGEX = Regex("(\\d),(\\d)")
    private val SPOKEN_3LETTER_ACRONYMS = listOf(
        Regex("^n\\.?\\s*g\\.?\\s*c\\.?(?=\\s|$|-)", RegexOption.IGNORE_CASE) to "NGC",
        Regex("^r\\.?\\s*c\\.?\\s*w\\.?(?=\\s|$|-)", RegexOption.IGNORE_CASE) to "RCW",
        Regex("^h\\.?\\s*c\\.?\\s*g\\.?(?=\\s|$|-)", RegexOption.IGNORE_CASE) to "HCG",
        Regex("^v\\.?\\s*d\\.?\\s*b\\.?(?=\\s|$|-\\d)", RegexOption.IGNORE_CASE) to "vdB",
    )
    private val SPOKEN_IC_ACRONYM_REGEX =
        Regex("^i\\.?\\s*c\\.?(?=\\s|$|-)", RegexOption.IGNORE_CASE)
    private val SPOKEN_SH2_REGEX = Regex(
        "^(?:sharpless|sharples|sharp\\s+less|sharp\\s+list|s\\.?\\s*h\\.?)\\s*2(?:[\\s-]+(?=\\S)|$)",
        RegexOption.IGNORE_CASE
    )
    private val SPOKEN_TA2_REGEX =
        Regex("^(?:taas|t\\.?\\s*a\\.?)\\s*2(?:[\\s-]+(?=\\S)|$)", RegexOption.IGNORE_CASE)
    private val DOTTED_SINGLE_PREFIX_REGEX = Regex("^([mchb])\\.\\s+", RegexOption.IGNORE_CASE)
    private val PREFIX_HYPHEN_REGEX = Regex("^(sh2|ta2|[a-z]+)-(\\d)", RegexOption.IGNORE_CASE)
    private val DIGITS_ONLY_REGEX = Regex("^\\d+$")
    private val NUMBER_TOKEN_SPLIT_REGEX = Regex("[\\s-]+")
    private val FLAMSTEED_QUERY_REGEX = Regex("^(\\d{1,3})\\s+([A-Za-z].*)$")
    private val BAYER_QUERY_REGEX = Regex("^([A-Za-z]+)(?:\\s+(\\d))?\\s+([A-Za-z].*)$")
    internal val ALIAS_SPLIT_REGEX = Regex("[/,=;]")
    private val WORD_SPLIT_REGEX = Regex("[\\s/,=;-]+")

    private class SpokenCatalogTarget(
        val bareName: String?,
        val labelCode: String
    )

    private val SPOKEN_CATALOG_PHRASES: Map<String, SpokenCatalogTarget> = buildMap {
        fun register(bareName: String?, labelCode: String, vararg phrases: String) {
            val target = SpokenCatalogTarget(bareName = bareName, labelCode = labelCode)
            for (phrase in phrases) {
                put(phrase, target)
            }
        }
        register(bareName = null, labelCode = "IC", "i see")
        register(bareName = null, labelCode = "M", "em")
        register(bareName = null, labelCode = "Abl", "able")
        register(bareName = "Messier", labelCode = "M", "messiah", "messy a", "macy a")
        register(bareName = "Caldwell", labelCode = "C", "coldwell", "cardwell")
        register(bareName = "Collinder", labelCode = "Col", "colander", "collander", "calendar")
        register(bareName = "Sharpless", labelCode = "Sh2", "sharples", "sharp less", "sharp list")
        register(bareName = "Abell", labelCode = "Abl", "abel", "adele", "a bell")
        register(bareName = "Barnard", labelCode = "B", "bernard", "bernhard")
        register(bareName = "Herschel", labelCode = "H", "hershel")
        register(bareName = "Harris", labelCode = "Har", "haris")
        register(
            bareName = "Lynga",
            labelCode = "Lynga",
            "lynga", "lyngaa", "linga", "lingaa", "linger", "lingua", "ling a", "lynn ga", "lin ga"
        )
        register(bareName = "Lyn", labelCode = "Lyn", "lynn", "lynne")
        register(bareName = null, labelCode = "Lyn", "lin")
        register(bareName = "Hickson", labelCode = "HCG", "hixon", "hicks on", "hick son")
        register(
            bareName = "van den Bergh",
            labelCode = "vdB",
            "vandenberg", "vandenbergh", "vandenburg", "van den berg", "van den burgh"
        )
        register(bareName = null, labelCode = "RCW", "are c w", "ar c w")
        register(bareName = "Gum", labelCode = "Gum", "gum")
        register(bareName = "Palomar", labelCode = "Palomar", "palomar", "polymer")
        register(bareName = null, labelCode = "Palomar", "pal")
        register(bareName = "Terzan", labelCode = "Terzan", "terzan", "tarzan", "tersan")
        register(
            bareName = "RASC Doubles",
            labelCode = "RDS",
            "brass double", "brass doubles",
            "rascal double", "rascal doubles",
            "rask double", "rask doubles",
            "ask double", "ask doubles"
        )
        register(bareName = "SAC Doubles", labelCode = "SaM", "sack double", "sack doubles")
        register(bareName = "SAC Asterisms", labelCode = "SaA", "sack asterism", "sack asterisms")
        register(bareName = "SAC Red Stars", labelCode = "SaR", "sack red star", "sack red stars")
    }

    internal val CANONICAL_GREEK_LETTERS = mapOf(
        "alpha" to "Alpha", "beta" to "Beta", "gamma" to "Gamma", "delta" to "Delta",
        "epsilon" to "Epsilon", "zeta" to "Zeta", "eta" to "Eta", "theta" to "Theta",
        "iota" to "Iota", "kappa" to "Kappa", "lambda" to "Lambda", "mu" to "Mu",
        "nu" to "Nu", "xi" to "Xi", "omicron" to "Omicron", "pi" to "Pi",
        "rho" to "Rho", "sigma" to "Sigma", "tau" to "Tau", "upsilon" to "Upsilon",
        "phi" to "Phi", "chi" to "Chi", "psi" to "Psi", "omega" to "Omega"
    )

    // English homophones only matched on final speech transcripts when followed by a valid constellation.
    private val GREEK_HOMOPHONES = mapOf(
        "pie" to "Pi",
        "row" to "Rho",
        "sigh" to "Psi",
        "new" to "Nu",
        "mew" to "Mu",
        "kai" to "Chi",
        "fee" to "Phi"
    )

    // Bare first words of multi-word constellations that must never be fuzzy-rewritten on their own.
    private val AMBIGUOUS_CONSTELLATION_PREFIXES = setOf(
        "ursa", "ursae", "canis", "canes", "canum", "corona", "coronae", "coma", "comae", "piscis"
    )

    internal val HEAD_WORD_STOPWORDS = setOf(
        "nebula", "galaxy", "cluster", "star", "stars", "double", "multiple", "globular",
        "open", "planetary", "dark", "dwarf", "cloud", "group", "ring", "southern", "northern",
        "eastern", "western", "upper", "lower", "central", "north", "south", "east", "west",
        "part", "great", "little", "small", "large", "bright", "faint", "blue", "white",
        "black", "lost", "false", "mini", "baby"
    )

    private val ONES = mapOf(
        "zero" to 0, "oh" to 0,
        "one" to 1, "two" to 2, "three" to 3, "four" to 4,
        "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9
    )

    private val TEENS = mapOf(
        "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14,
        "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19
    )

    private val TENS = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90
    )

    // Multi-letter catalog prefixes only (single letters like "M", "C", "B", "H" poison speech decoders).
    private val CATALOG_PREFIX_HINTS = listOf(
        "Messier",
        "NGC",
        "IC",
        "Caldwell",
        "Collinder",
        "Herschel",
        "Barnard",
        "Sharpless",
        "RCW",
        "van den Bergh",
        "Abell",
        "Arp",
        "Hickson",
        "HCG",
        "Harris",
        "Lynga",
        "TAAS",
        "RASC Doubles",
        "SAC Doubles",
        "SAC Asterisms",
        "SAC Red Stars"
    )

    internal val CATALOG_DISPLAY_NAME_BY_LABEL = mapOf(
        "M" to "Messier",
        "C" to "Caldwell",
        "Col" to "Collinder",
        "H" to "Herschel",
        "B" to "Barnard",
        "Sh2" to "Sharpless",
        "RCW" to "RCW",
        "vdB" to "van den Bergh",
        "Abl" to "Abell",
        "Arp" to "Arp",
        "HCG" to "Hickson",
        "Har" to "Harris",
        "Lyn" to "Lynga",
        "Ta2" to "TAAS",
        "RDS" to "RASC Doubles",
        "SaA" to "SAC Asterisms",
        "SaM" to "SAC Doubles",
        "SaR" to "SAC Red Stars"
    )

    internal val CATALOG_VOCABULARY_NAMES = CATALOG_DISPLAY_NAME_BY_LABEL.values + "RASC"

    internal val SOLAR_SYSTEM_NAMES = listOf(
        "Mercury", "Venus", "Mars", "Jupiter", "Saturn",
        "Uranus", "Neptune", "Pluto", "Moon", "Ceres", "Vesta", "Pallas"
    )

    // High-value OOV Latin constellation genitives and phonetically tricky star/DSO names.
    private val CURATED_ASTRONOMY_HINTS = listOf(
        "Cygni", "Tauri", "Orionis", "Lyrae", "Persei", "Aurigae", "Boötis", "Andromedae",
        "Geminorum", "Aquilae", "Pegasi", "Cassiopeiae", "Draconis", "Ursae Majoris",
        "Ursae Minoris", "Canis Majoris", "Scorpii", "Sagittarii", "Centauri", "Leonis",
        "Virginis", "Herculis", "Ophiuchi", "Cephei", "Carinae", "Eridani", "Arietis",
        "Cancri", "Piscium", "Aquarii", "Capricorni", "Velorum", "Crucis", "Hydrae",
        "Maia", "Merope", "Electra", "Alcyone", "Pleiades", "Hyades", "Praesepe",
        "Palomar", "Terzan",
        "Albireo", "Betelgeuse", "Aldebaran", "Arcturus", "Antares", "Fomalhaut", "Procyon",
        "Capella", "Altair", "Deneb", "Vega", "Rigel", "Sirius", "Alcor", "Mizar",
        "Almach", "Algol", "Polaris", "Andromeda", "Triangulum", "Cassiopeia", "Ophiuchus",
        "Orion Nebula"
    )

    private val allGenitives: List<String> by lazy {
        ConstellationData.CONSTELLATIONS.mapNotNull { it.genitive.takeIf(String::isNotEmpty) }
    }

    internal val nominativeToGenitive: Map<String, String> by lazy {
        buildMap {
            for (info in ConstellationData.CONSTELLATIONS) {
                if (info.genitive.isNotEmpty()) {
                    put(stripAccents(info.name).lowercase(), info.genitive)
                    put(stripAccents(info.genitive).lowercase(), info.genitive)
                }
            }
        }
    }

    internal val constellationGenitiveByCodeOrName: Map<String, String> by lazy {
        buildMap {
            for (info in ConstellationData.CONSTELLATIONS) {
                if (info.genitive.isNotEmpty()) {
                    put(info.code.lowercase(), info.genitive)
                    put(stripAccents(info.name).lowercase(), info.genitive)
                }
            }
        }
    }

    internal fun isNonRealName(s: String): Boolean =
        s.equals("none", ignoreCase = true) ||
                s.equals("nl", ignoreCase = true) ||
                CatalogObject.isTechnicalDesignation(s)

    internal fun stripAccents(s: String): String {
        if (s.all { it.code <= 127 }) return s
        val sb = StringBuilder(s.length)
        for (ch in s) {
            val mapped = when (ch) {
                'à', 'á', 'â', 'ã', 'ä', 'å', 'ā' -> 'a'
                'À', 'Á', 'Â', 'Ã', 'Ä', 'Å', 'Ā' -> 'A'
                'ç' -> 'c'
                'Ç' -> 'C'
                'è', 'é', 'ê', 'ë' -> 'e'
                'È', 'É', 'Ê', 'Ë' -> 'E'
                'ì', 'í', 'î', 'ï' -> 'i'
                'Ì', 'Í', 'Î', 'Ï' -> 'I'
                'ñ' -> 'n'
                'Ñ' -> 'N'
                'ò', 'ó', 'ô', 'õ', 'ö', 'ø' -> 'o'
                'Ò', 'Ó', 'Ô', 'Õ', 'Ö', 'Ø' -> 'O'
                'ś' -> 's'
                'Ś' -> 'S'
                'ù', 'ú', 'û', 'ü' -> 'u'
                'Ù', 'Ú', 'Û', 'Ü' -> 'U'
                'ý', 'ÿ' -> 'y'
                'Ý' -> 'Y'
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    internal fun compactAlpha(s: String): String {
        val stripped = stripAccents(s)
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            val low = ch.lowercaseChar()
            if (low in 'a'..'z') {
                sb.append(low)
            }
        }
        return sb.toString()
    }

    /**
     * Compact Metaphone-style key collapsing common astronomical Latin/Greek/Arabic sound-alikes
     * (`c\[eiy\] -> s`, `ph -> f`, `g\[eiy\] -> j`, `d -> t`, `b -> p`, interior vowels dropped).
     */
    internal fun phoneticKey(s: String): String {
        var w = compactAlpha(s)
        if (w.isEmpty()) return ""
        if (w.length >= 2 && (w.startsWith("kn") || w.startsWith("gn") || w.startsWith("pn") || w.startsWith(
                "wr"
            ) || w.startsWith("ps"))
        ) {
            w = w.substring(1)
        } else if (w.startsWith("wh")) {
            w = "w" + w.substring(2)
        } else if (w.startsWith("x")) {
            w = "s" + w.substring(1)
        }
        w = w.replace("ph", "f")
            .replace("gh", "k")
            .replace("ck", "k")
            .replace("sch", "sk")
            .replace("sh", "x")
            .replace("ch", "x")
            .replace("th", "0")

        val transformed = StringBuilder(w.length)
        for (i in w.indices) {
            val ch = w[i]
            val next = w.getOrNull(i + 1)
            val mapped = when (ch) {
                'c' -> if (next == 'e' || next == 'i' || next == 'y') 's' else 'k'
                'q' -> 'k'
                'g' -> if (next == 'e' || next == 'i' || next == 'y') 'j' else 'g'
                'z' -> 's'
                'd' -> 't'
                'b' -> 'p'
                'v' -> 'f'
                else -> ch
            }
            transformed.append(mapped)
        }

        val t = transformed.toString()
        val out = StringBuilder(t.length)
        val first = if (t[0] in "aeiouy") 'A' else t[0]
        out.append(first)
        for (i in 1 until t.length) {
            val raw = t[i]
            if (raw in "aeiouyhw") continue
            val ch = if (raw == 'j' || raw == 'g') 'k' else raw
            if (ch != out[out.length - 1]) {
                out.append(ch)
            }
        }
        return out.toString()
    }

    private fun articulatoryGroup(ch: Char): Int = when (ch) {
        'p', 't', 'k' -> 1
        'm', 'n' -> 2
        's', 'x' -> 3
        else -> 0
    }

    internal fun damerauLevenshtein(
        a: String,
        b: String,
        articulatoryWeights: Boolean = false
    ): Double {
        if (a == b) return 0.0
        val la = a.length
        val lb = b.length
        if (la == 0) return lb.toDouble()
        if (lb == 0) return la.toDouble()
        var prev2 = DoubleArray(lb + 1)
        var prev1 = DoubleArray(lb + 1) { it.toDouble() }
        var cur = DoubleArray(lb + 1)
        for (i in 1..la) {
            cur[0] = i.toDouble()
            val ca = a[i - 1]
            val ga = if (articulatoryWeights) articulatoryGroup(ca) else 0
            for (j in 1..lb) {
                val cb = b[j - 1]
                val subCost = when {
                    ca == cb -> 0.0
                    ga != 0 && ga == articulatoryGroup(cb) -> 0.55
                    else -> 1.0
                }
                var best = minOf(prev1[j] + 1.0, cur[j - 1] + 1.0, prev1[j - 1] + subCost)
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    best = minOf(best, prev2[j - 2] + 1.0)
                }
                cur[j] = best
            }
            val tmp = prev2
            prev2 = prev1
            prev1 = cur
            cur = tmp
        }
        return prev1[lb]
    }

    /**
     * Combined phonetic + lexical normalized distance (`0.0` = exact, lower is closer).
     * Uses articulatory-weighted phonetic Damerau-Levenshtein (plosives, nasals, sibilants) for
     * ASR sound-alikes alongside unweighted lexical Damerau-Levenshtein for keyboard typos.
     */
    fun fuzzyScore(query: String, candidate: String): Double {
        val qa = compactAlpha(query)
        val ca = compactAlpha(candidate)
        if (qa.isEmpty() || ca.isEmpty()) return 1.0
        val qp = phoneticKey(qa)
        val cp = phoneticKey(ca)
        val pDist =
            damerauLevenshtein(qp, cp, articulatoryWeights = true) / maxOf(qp.length, cp.length, 1)
        val tDist = damerauLevenshtein(qa, ca) / maxOf(qa.length, ca.length, 1)
        val startPenalty = if (qa[0] != ca[0] && qp[0] != cp[0]) 0.05 else 0.0
        val blended = 0.65 * pDist + 0.35 * tDist + startPenalty
        val pureLexical = tDist + if (pDist > 0.5) 0.04 else 0.0
        return minOf(blended, pureLexical)
    }

    private fun sanitizePhrase(raw: String): String = raw
        .replace('\u2018', '\'')
        .replace('\u2019', '\'')
        .replace(WHITESPACE_REGEX, " ")
        .trim()

    /**
     * Normalizes a raw speech-recognition transcript into a clean catalog/list search query.
     * When [isFinal] is `false` (partial streaming transcript), speculative fuzzy genitive rewrites
     * and English-word Greek homophones are held back so multi-word phrases are not rewritten mid-speech.
     */
    fun normalizeSpokenSearchQuery(raw: String, isFinal: Boolean = true): String {
        var s = sanitizePhrase(raw).trim { it in " .,!?;:\"'()[]{}" }
        if (s.isEmpty()) return ""

        // Strip thousands separators inside numbers (e.g. "NGC 7,000" -> "NGC 7000")
        while (THOUSANDS_COMMA_REGEX.containsMatchIn(s)) {
            s = THOUSANDS_COMMA_REGEX.replace(s, "$1$2")
        }

        // Normalize spoken catalog prefixes & homophones (run Sh2/Ta2 before generic catalog lookup)
        for ([acronymRegex, canonical] in SPOKEN_3LETTER_ACRONYMS) {
            s = acronymRegex.replace(s, canonical)
        }
        s = SPOKEN_IC_ACRONYM_REGEX.replace(s, "IC")
        s = DOTTED_SINGLE_PREFIX_REGEX.replace(s, "$1 ")
        s =
            SPOKEN_SH2_REGEX.replace(s) { if (it.value.endsWith(' ') || it.value.endsWith('-')) "Sh2 " else "Sh2" }
        s =
            SPOKEN_TA2_REGEX.replace(s) { if (it.value.endsWith(' ') || it.value.endsWith('-')) "Ta2 " else "Ta2" }
        s = PREFIX_HYPHEN_REGEX.replace(s, "$1 $2")
        s = s.replace(WHITESPACE_REGEX, " ").trim()

        SPOKEN_CATALOG_PHRASES[s.lowercase()]?.bareName?.let { return it }

        // Convert spoken number words when preceded by a recognized catalog alias or spoken homophone
        if (' ' in s) {
            val words = s.split(' ')
            for (prefixWordCount in minOf(3, words.size - 1) downTo 1) {
                val prefix = words.take(prefixWordCount).joinToString(" ").trimEnd(',', '.')
                val resolvedLabel = SPOKEN_CATALOG_PHRASES[prefix.lowercase()]?.labelCode
                    ?: CatalogDatabase.resolveCatalogLabelAlias(prefix)
                if (resolvedLabel != null) {
                    val rest = words.drop(prefixWordCount).joinToString(" ")
                    val parsedNumber = parseSpokenCatalogNumber(rest)
                    if (parsedNumber != null) {
                        s = "$resolvedLabel $parsedNumber"
                        break
                    }
                }
            }
        }

        // Canonicalize recognized designations (e.g. "Messier 31" -> "M31", "NGC 7000" -> "NGC7000");
        // preserve "Lynga <N>" so search returns both cluster "Lynga N" and catalog entry "Lyn N".
        val designation = CatalogDatabase.parseCatalogDesignation(s)
        if (designation != null) {
            return if (designation.first == "Lyn" && s.startsWith("Lynga", ignoreCase = true)) {
                "Lynga ${designation.second}"
            } else {
                CatalogObject.formatDesignation(designation.first, designation.second)
            }
        }

        normalizeBayerOrFlamsteed(
            raw = s,
            allowFuzzyGenitive = isFinal,
            allowGreekHomophones = isFinal
        )?.let { return it }

        return s
    }

    /**
     * Normalizes Bayer (`"Alpha Cygnus"`, `"Alpha Sydney"`, `"Beta 1 Cyngi"`, `"Alpha Bootis"`) and
     * Flamsteed (`"61 Sydney"`, `"61 Cyngi"`) star designations into canonical `<StarPrefix> <Genitive>` form.
     */
    fun normalizeBayerOrFlamsteed(
        raw: String,
        allowFuzzyGenitive: Boolean = true,
        allowGreekHomophones: Boolean = false
    ): String? {
        val s = sanitizePhrase(raw)
        if (s.isEmpty()) return null

        val starPrefix: String
        val rawConstellation: String
        var usedGreekHomophone = false

        val flamsteed = FLAMSTEED_QUERY_REGEX.matchEntire(s)
        if (flamsteed != null) {
            starPrefix = flamsteed.groupValues[1]
            rawConstellation = flamsteed.groupValues[2].trim()
        } else {
            val bayer = BAYER_QUERY_REGEX.matchEntire(s) ?: return null
            val greekToken = bayer.groupValues[1].lowercase()
            val component = bayer.groupValues[2]
            val canonicalGreek = CANONICAL_GREEK_LETTERS[greekToken]
                ?: if (allowGreekHomophones) {
                    GREEK_HOMOPHONES[greekToken]?.also { usedGreekHomophone = true }
                } else {
                    null
                }
                ?: return null
            starPrefix = if (component.isEmpty()) canonicalGreek else "$canonicalGreek $component"
            rawConstellation = bayer.groupValues[3].trim()
        }

        val normalizedKey = stripAccents(rawConstellation).lowercase()
        if (normalizedKey in AMBIGUOUS_CONSTELLATION_PREFIXES) return null

        nominativeToGenitive[normalizedKey]?.let { genitive ->
            return "$starPrefix $genitive"
        }

        if (!allowFuzzyGenitive) return null

        val maxGenitiveScore = if (usedGreekHomophone) 0.25 else 0.48
        var bestGenitive: String? = null
        var bestScore = Double.MAX_VALUE
        for (genitive in allGenitives) {
            val score = fuzzyScore(rawConstellation, genitive)
            if (score < bestScore) {
                bestScore = score
                bestGenitive = genitive
            }
        }
        return if (bestGenitive != null && bestScore <= maxGenitiveScore) {
            "$starPrefix $bestGenitive"
        } else {
            null
        }
    }

    /**
     * Expands [query] into `0..3` close phonetic/lexical search terms from [vocabulary] in `< 0.5 ms`.
     * Uses a tight threshold (`<= 0.25`) when [query] already matches a word or prefix in [vocabulary],
     * and opens up (`<= 0.46`) when no exact or prefix match exists.
     */
    fun expandSearchTerms(
        query: String,
        vocabulary: FuzzySearchVocabulary
    ): List<ScoredSearchTerm> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Recover typed/unnormalized Bayer or Flamsteed queries (e.g. "Alpha Bootis", "Alpha Cyngi", "61 Cyngi");
        // if already canonical (e.g. "Pi Orionis"), return emptyList() so it does not expand to the whole constellation.
        val normalizedStar = normalizeBayerOrFlamsteed(
            raw = trimmed,
            allowFuzzyGenitive = true,
            allowGreekHomophones = false
        )
        if (normalizedStar != null) {
            val alreadyCanonical = normalizedStar.length == trimmed.length &&
                    normalizedStar.indices.all { i ->
                        val a = normalizedStar[i]
                        val b = trimmed[i]
                        if (a.code <= 127 && b.code <= 127) a.equals(
                            b,
                            ignoreCase = true
                        ) else a == b
                    }
            return if (alreadyCanonical) {
                emptyList()
            } else {
                listOf(ScoredSearchTerm(normalizedStar, 0.05))
            }
        }

        // Skip numeric catalog designations, bare catalog prefixes, and broad type stopwords
        if (trimmed.any { it.isDigit() }) return emptyList()
        if (CatalogDatabase.resolveCatalogLabelAlias(trimmed) != null ||
            trimmed.lowercase() in HEAD_WORD_STOPWORDS
        ) {
            return emptyList()
        }
        val qa = compactAlpha(trimmed)
        if (qa.length < 3) return emptyList()

        val hasExactOrPrefix = qa in vocabulary.compactTerms ||
                qa in vocabulary.compactWords ||
                vocabulary.compactWords.any { it.startsWith(qa) }
        val maxScore = if (hasExactOrPrefix) EXACT_PREFIX_MAX_SCORE else OPEN_FUZZY_MAX_SCORE

        val results = ArrayList<ScoredSearchTerm>(MAX_EXPANDED_TERMS)
        val nomGen = nominativeToGenitive[stripAccents(trimmed).lowercase()]
        if (nomGen != null && !nomGen.equals(trimmed, ignoreCase = true)) {
            results.add(ScoredSearchTerm(nomGen, 0.05))
        }

        val candidates = ArrayList<ScoredSearchTerm>()
        for (term in vocabulary.terms) {
            if (term.equals(trimmed, ignoreCase = true)) continue
            val isAscii = term.all { it.code <= 127 }
            val ca = compactAlpha(term)
            if (ca == qa && isAscii) continue
            val score = if (!isAscii && ca != qa && ca.startsWith(qa)) {
                0.20
            } else {
                fuzzyScore(trimmed, term)
            }
            if (score <= maxScore) {
                candidates.add(ScoredSearchTerm(term, score))
            }
        }
        if (candidates.isEmpty()) return results

        candidates.sortBy { it.score }
        val scoreCeiling = minOf(maxScore, candidates[0].score + MAX_SCORE_GAP_FROM_BEST)
        for (cand in candidates) {
            if (cand.score > scoreCeiling) break
            if (results.none { it.term.equals(cand.term, ignoreCase = true) }) {
                results.add(cand)
                if (results.size >= MAX_EXPANDED_TERMS) break
            }
        }
        return results
    }

    /**
     * Whether [query] should apply [relevanceTier] ordering rather than pure catalog-order browsing.
     * Broad prefix/stopword searches (`"M"`, `"NGC"`, `"Nebula"`) keep native SQLite ordering.
     */
    fun shouldRankByRelevance(query: String, extraTerms: List<ScoredSearchTerm>): Boolean {
        if (extraTerms.isNotEmpty()) return true
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return false
        if (CatalogDatabase.resolveCatalogLabelAlias(trimmed) != null ||
            trimmed.lowercase() in HEAD_WORD_STOPWORDS
        ) {
            return false
        }
        if (CatalogDatabase.parseCatalogDesignation(trimmed) != null) return true
        return compactAlpha(trimmed).length >= 3
    }

    /**
     * Assigns [obj] to a relevance tier (`0` = strongest match, `1` = secondary prefix / close match,
     * `2` = interior substring / wider fuzzy match, `3` = no match) for sorting and in-memory filtering.
     */
    fun relevanceTier(
        obj: CatalogObject,
        query: String,
        extraTerms: List<ScoredSearchTerm>,
        notePreview: String? = null
    ): Int {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return 0

        val parsed = CatalogDatabase.parseCatalogDesignation(trimmed)
        if (parsed != null &&
            obj.catalogLabel.equals(parsed.first, ignoreCase = true) &&
            obj.catalogEntry.equals(parsed.second, ignoreCase = true)
        ) {
            return 0
        }

        if (matchesExactAliasOrWord(obj, trimmed)) return 0

        var hasNearExactExtra = false
        for (extra in extraTerms) {
            if (extra.score <= NEAR_EXACT_SCORE_LIMIT) {
                hasNearExactExtra = true
                if (matchesExactAliasOrWord(obj, extra.term)) return 0
            }
        }

        if (matchesWordPrefix(obj, trimmed)) {
            return if (hasNearExactExtra) 1 else 0
        }

        for (extra in extraTerms) {
            if (extra.score <= EXACT_PREFIX_MAX_SCORE && matchesCatalogObject(obj, extra.term)) {
                return 1
            }
        }

        if (matchesCatalogObject(obj, trimmed, notePreview)) return 2
        if (extraTerms.any { matchesCatalogObject(obj, it.term) }) return 2
        return 3
    }

    private fun matchesExactAliasOrWord(obj: CatalogObject, term: String): Boolean {
        val labelAlias = CatalogDatabase.resolveCatalogLabelAlias(term)
        if (labelAlias != null && obj.catalogLabel.equals(labelAlias, ignoreCase = true)) {
            return true
        }
        if (term.any { it.isDigit() }) {
            val normCompact = stripAccents(term).replace(" ", "")
            if (stripAccents(obj.catalogEntry).replace(" ", "")
                    .equals(normCompact, ignoreCase = true) ||
                stripAccents(obj.designation).replace(" ", "")
                    .equals(normCompact, ignoreCase = true)
            ) {
                return true
            }
            val cn = obj.commonName
            if (cn.isNullOrBlank() || cn.equals("none", ignoreCase = true) || cn.equals(
                    "nl",
                    ignoreCase = true
                )
            ) {
                return false
            }
            if ('/' !in cn && ',' !in cn && '=' !in cn && ';' !in cn) {
                return stripAccents(cn).replace(" ", "").equals(normCompact, ignoreCase = true)
            }
            return cn.split(ALIAS_SPLIT_REGEX)
                .any { stripAccents(it).replace(" ", "").equals(normCompact, ignoreCase = true) }
        }
        val ta = compactAlpha(term)
        return ta.isNotEmpty() && (matchesFieldExactOrWord(obj.catalogEntry, ta) ||
                matchesFieldExactOrWord(obj.designation, ta) ||
                (!obj.commonName.isNullOrBlank() && !obj.isFakeCommonName && matchesFieldExactOrWord(
                    obj.commonName,
                    ta
                )))
    }

    private fun matchesFieldExactOrWord(field: String, targetAlpha: String): Boolean {
        for (alias in field.split(ALIAS_SPLIT_REGEX)) {
            if (compactAlpha(alias) == targetAlpha) return true
        }
        for (word in field.split(WORD_SPLIT_REGEX)) {
            if (compactAlpha(word) == targetAlpha) return true
        }
        return false
    }

    private fun matchesWordPrefix(obj: CatalogObject, term: String): Boolean {
        if (term.any { it.isDigit() }) return false
        val ta = compactAlpha(term)
        return ta.isNotEmpty() && (matchesFieldPrefix(obj.catalogEntry, ta) ||
                matchesFieldPrefix(obj.designation, ta) ||
                (!obj.commonName.isNullOrBlank() && !obj.isFakeCommonName && matchesFieldPrefix(
                    obj.commonName,
                    ta
                )))
    }

    private fun matchesFieldPrefix(field: String, targetAlpha: String): Boolean {
        for (word in field.split(WORD_SPLIT_REGEX)) {
            if (compactAlpha(word).startsWith(targetAlpha)) return true
        }
        return false
    }

    /**
     * Builds speech-bias phrases from a collection of [CatalogObject]s, extracting only real
     * common names (`!commonName.isNullOrBlank() && !isFakeCommonName`) as context hints.
     */
    fun buildCatalogBiasPhrases(
        objects: Iterable<CatalogObject>,
        maxCount: Int = VoiceDictationOptions.MAX_BIAS_PHRASES
    ): List<String> = buildBiasPhrases(
        contextNames = objects.mapNotNull { obj ->
            if (obj.commonName.isNullOrBlank() || obj.isFakeCommonName) null else obj.skyMapLabel
        },
        maxCount = maxCount
    )

    /**
     * Builds a deduplicated, context-prioritized list of short speech-bias phrases
     * (capped at [maxCount], excluding single-character tokens that degrade decoders).
     */
    fun buildBiasPhrases(
        contextNames: Iterable<String> = emptyList(),
        maxCount: Int = VoiceDictationOptions.MAX_BIAS_PHRASES
    ): List<String> {
        if (maxCount <= 0) return emptyList()
        val seen = HashSet<String>()
        val result = ArrayList<String>()

        fun tryAdd(raw: String): Boolean {
            if (result.size >= maxCount) return false
            val cleaned = sanitizePhrase(raw)
            if (cleaned.length < 2) return false
            if (seen.add(cleaned.lowercase())) {
                result.add(cleaned)
                return true
            }
            return false
        }

        for (prefix in CATALOG_PREFIX_HINTS) tryAdd(prefix)
        var addedContext = 0
        for (name in contextNames) {
            if (addedContext >= MAX_CONTEXT_BIAS_PHRASES) break
            if (tryAdd(name)) addedContext++
        }
        for (planet in SOLAR_SYSTEM_NAMES) tryAdd(planet)
        for (hint in CURATED_ASTRONOMY_HINTS) tryAdd(hint)
        return result
    }

    /**
     * Matches an in-memory [CatalogObject] (and optional observation note preview) against a
     * search query, supporting substring, accent-stripped, space-collapsed, and catalog
     * designation alias matches (e.g. `"Ma i a"` -> `"Maia"`, `"Bootis"` -> `"Alpha Boötis"`).
     */
    fun matchesCatalogObject(
        obj: CatalogObject,
        query: String,
        notePreview: String? = null
    ): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        val strippedQuery = stripAccents(trimmed)
        val strippedDisplay = stripAccents(obj.displayName)
        val strippedDesignation = stripAccents(obj.designation)
        val strippedCommon = obj.commonName?.let(::stripAccents)
        if (strippedDisplay.contains(strippedQuery, ignoreCase = true) ||
            strippedDesignation.contains(strippedQuery, ignoreCase = true) ||
            strippedCommon?.contains(strippedQuery, ignoreCase = true) == true ||
            notePreview?.let(::stripAccents)?.contains(strippedQuery, ignoreCase = true) == true
        ) {
            return true
        }
        val compactQuery = strippedQuery.replace(" ", "")
        if (strippedDesignation.replace(" ", "").contains(compactQuery, ignoreCase = true)) {
            return true
        }
        if (compactQuery.length >= 3 && (
                    strippedDisplay.replace(" ", "").contains(compactQuery, ignoreCase = true) ||
                            strippedCommon?.replace(" ", "")
                                ?.contains(compactQuery, ignoreCase = true) == true
                    )
        ) {
            return true
        }
        val labelAlias = CatalogDatabase.resolveCatalogLabelAlias(trimmed)
        if (labelAlias != null && obj.catalogLabel.equals(labelAlias, ignoreCase = true)) {
            return true
        }
        val parsed = CatalogDatabase.parseCatalogDesignation(trimmed)
        return parsed != null && obj.catalogLabel.equals(parsed.first, ignoreCase = true) &&
                obj.catalogEntry.equals(parsed.second, ignoreCase = true)
    }

    private fun parseSpokenCatalogNumber(raw: String): String? {
        val tokens = raw.lowercase()
            .split(NUMBER_TOKEN_SPLIT_REGEX)
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null

        val hasMagnitudeWord = tokens.any { it == "hundred" || it == "thousand" }
        val isAllNumberTokens = tokens.all { token ->
            token in ONES || token in TEENS || token in TENS ||
                    token == "hundred" || token == "thousand" ||
                    (hasMagnitudeWord && token == "and") ||
                    DIGITS_ONLY_REGEX.matches(token)
        }
        if (!isAllNumberTokens) return null

        return if (hasMagnitudeWord) {
            parsePlaceValueNumber(tokens)
        } else {
            parseChunkedNumber(tokens)
        }
    }

    private fun parsePlaceValueNumber(tokens: List<String>): String? {
        var total = 0
        var current = 0
        for (token in tokens) {
            when {
                token == "and" -> continue
                token in ONES -> current += ONES.getValue(token)
                token in TEENS -> current += TEENS.getValue(token)
                token in TENS -> current += TENS.getValue(token)
                DIGITS_ONLY_REGEX.matches(token) -> current += token.toIntOrNull() ?: return null
                token == "hundred" -> {
                    current = (if (current == 0) 1 else current) * 100
                }

                token == "thousand" -> {
                    total += (if (current == 0) 1 else current) * 1000
                    current = 0
                }

                else -> return null
            }
        }
        val value = total + current
        return if (value > 0) value.toString() else null
    }

    private fun parseChunkedNumber(tokens: List<String>): String? {
        val out = StringBuilder()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            val tensVal = TENS[token]
            if (tensVal != null) {
                val nextOnes = tokens.getOrNull(i + 1)?.let { ONES[it] }
                if (nextOnes != null && nextOnes in 1..9) {
                    out.append(tensVal + nextOnes)
                    i += 2
                } else {
                    out.append(tensVal)
                    i += 1
                }
            } else if (token in ONES) {
                out.append(ONES.getValue(token))
                i += 1
            } else if (token in TEENS) {
                out.append(TEENS.getValue(token))
                i += 1
            } else if (DIGITS_ONLY_REGEX.matches(token)) {
                out.append(token)
                i += 1
            } else {
                return null
            }
        }
        val result = out.toString()
        return result.ifEmpty { null }
    }
}
