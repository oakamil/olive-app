// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

data class SkylistExportResult(
    val content: String,
    val exportedCount: Int,
    val skippedNames: List<String>
)

/**
 * Parser, designation normalizer, and exporter for SkySafari observing lists (`.skylist`,
 * `SkySafariObservingListVersion=3.0`).
 */
object SkySafariSkylist {

    private val SKYSAFARI_NATIVE_LABELS = setOf(
        "M", "NGC", "IC", "C", "Col", "B", "Sh2", "Abl", "Arp", "HCG", "vdB", "RCW"
    )

    private const val SUPERSCRIPTS = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    private const val GREEK_LOWER_CHARS = "αβγδεζηθικλμνξοπρστυφχψω"

    // Maps full name ("alpha"), 3-letter Bayer ("alp"), Unicode Greek ("α"), Windows-1252 micro ("µ"), and "ς" to canonical full name.
    private val BAYER_BY_TOKEN: Map<String, String> by lazy {
        buildMap {
            VoiceSearchNormalizer.CANONICAL_GREEK_LETTERS.values.forEachIndexed { i, full ->
                put(full.lowercase(), full)
                put(full.take(3).lowercase(), full)
                put(GREEK_LOWER_CHARS[i].toString(), full)
            }
            put("\u00b5", "Mu")
            put("ς", "Sigma")
        }
    }

    private val CODE_BY_LOWER: Map<String, String> by lazy {
        ConstellationData.CONSTELLATIONS.associate { it.code.lowercase() to it.code }
    }

    private val GENITIVE_TO_CODE: Map<String, String> by lazy {
        ConstellationData.CONSTELLATIONS
            .filter { it.genitive.isNotEmpty() }
            .associate { VoiceSearchNormalizer.stripAccents(it.genitive).lowercase() to it.code }
    }

    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val LYNGA_NAME_REGEX = Regex("^lyng[aå]\\s*\\d+[a-z]?$", RegexOption.IGNORE_CASE)
    private val ACO_PREFIX_REGEX = Regex("^aco\\b", RegexOption.IGNORE_CASE)
    private val ABELL_NUM_REGEX = Regex("^abell?\\s*\\d+$", RegexOption.IGNORE_CASE)
    private val GALAXY_CLUSTER_HINT_REGEX =
        Regex("^(?:aco|pgc|ugc|mcg|cgcg)\\b", RegexOption.IGNORE_CASE)
    private val SHARPLESS_SPACED_REGEX =
        Regex("^(?:sh|sharpless)\\s+2\\s*[- ]\\s*(\\d+[a-z]?)$", RegexOption.IGNORE_CASE)
    private val HR_HIP_REGEX = Regex("^(HR|HIP)\\s*(\\d+)$", RegexOption.IGNORE_CASE)
    private val FLAMSTEED_REGEX = Regex("^(\\d+)\\s+(.+)$")
    private val BAYER_OR_COMBINED_REGEX =
        Regex("^(?:(\\d+)\\s+)?([A-Za-z\\u00B5Α-Ωα-ω]+)\\s*(\\d)?\\s+(.+)$")
    private val COMPONENT_SUFFIX_REGEX = Regex("\\s+(?:[A-F]|AB|AC|BC|CD)$")
    internal val ALIAS_SPLIT_REGEX = Regex("\\s+[/=]\\s+|\\s*[,;]\\s*")
    private val MELOTTE_REGEX = Regex("^(?:Mel|Melotte)\\s*(\\d+)$", RegexOption.IGNORE_CASE)
    private val RECOGNIZED_DSO_CROSS_ID_REGEX = Regex(
        "^(?:Palomar|Terzan|Gum|Berkeley|Stock|Trumpler|King|Blanco|Ruprecht|Pismis|Dolidze|Czernik|Lyng[aå]|Liller|Ton|PK|ESO|STF|HR|HD|HIP|SAO)\\s*\\d\\S*$",
        RegexOption.IGNORE_CASE
    )
    private val GCVS_VAR_REGEX = Regex("^([A-Z]{1,2}|V\\s*\\d{3,4})\\s+([A-Za-z]{3})$")
    private val SHORT_STELLAR_CROSS_ID_REGEX =
        Regex("^([A-Za-z]+(?:\\s*\\d(?:/\\d)?)?|\\d+)\\s+([A-Za-z]{3})$")
    private val ALIAS_ABBREV_REGEX =
        Regex("^(mel|melotte|pal|ter|tr)\\s*(\\d+[a-z]?)$")
    private val GCVS_V_SPACE_REGEX = Regex("^v\\s+(\\d{3,4}\\s+[a-z]{3})$")

    private data class RawSkylistBlock(
        val fileOrder: Int,
        val defaultIndex: Int?,
        val objectIdType: Int?,
        val catalogNumbers: List<String>,
        val commonNames: List<String>
    )

    fun parse(content: String): ParsedCsvImport? {
        val text = content.removePrefix("\uFEFF")
        var checkedHeaderLines = 0
        var recognizedHeader = false
        var sortedBy: String? = null
        val blocks = mutableListOf<RawSkylistBlock>()
        var inBlock = false
        var objectIdType: Int? = null
        var defaultIndex: Int? = null
        var catalogNumbers = mutableListOf<String>()
        var commonNames = mutableListOf<String>()

        fun flushBlock() {
            if (catalogNumbers.isNotEmpty() || commonNames.isNotEmpty()) {
                blocks.add(
                    RawSkylistBlock(
                        fileOrder = blocks.size,
                        defaultIndex = defaultIndex,
                        objectIdType = objectIdType,
                        catalogNumbers = catalogNumbers.distinct(),
                        commonNames = commonNames.distinct()
                    )
                )
            }
            inBlock = false
            objectIdType = null
            defaultIndex = null
            catalogNumbers = mutableListOf()
            commonNames = mutableListOf()
        }

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (!recognizedHeader) {
                if (line.startsWith("SkySafariObservingListVersion=", ignoreCase = true) ||
                    line.equals("SkyObject=BeginObject", ignoreCase = true)
                ) {
                    recognizedHeader = true
                } else if (++checkedHeaderLines >= 5) {
                    return null
                }
            }
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) continue
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()

            when {
                key.equals("SkyObject", ignoreCase = true) &&
                        value.equals("BeginObject", ignoreCase = true) -> {
                    if (inBlock) flushBlock()
                    inBlock = true
                }

                (key.equals("EndObject", ignoreCase = true) &&
                        value.equals("SkyObject", ignoreCase = true)) ||
                        (key.equals("SkyObject", ignoreCase = true) &&
                                value.equals("EndObject", ignoreCase = true)) -> {
                    if (inBlock) flushBlock()
                }

                !inBlock && key.equals("SortedBy", ignoreCase = true) -> sortedBy = value

                inBlock && key.equals("ObjectID", ignoreCase = true) -> {
                    val first = value.substringBefore(',').trim().toIntOrNull()
                    if (first != null && first > 0) objectIdType = first
                }

                inBlock && key.equals("CatalogNumber", ignoreCase = true) && value.isNotEmpty() ->
                    catalogNumbers.add(value)

                inBlock && key.equals("CommonName", ignoreCase = true) && value.isNotEmpty() ->
                    commonNames.add(value)

                inBlock && key.equals("DefaultIndex", ignoreCase = true) ->
                    defaultIndex = value.toIntOrNull()
            }
        }
        if (!recognizedHeader) return null
        if (inBlock) flushBlock()

        val useDefaultIndex =
            (sortedBy == null || sortedBy.equals("Default Order", ignoreCase = true)) &&
                    blocks.isNotEmpty() &&
                    blocks.all { (it.defaultIndex ?: -1) >= 0 } &&
                    blocks.map { it.defaultIndex }.distinct().size == blocks.size

        val orderedBlocks = if (useDefaultIndex) {
            blocks.sortedWith(compareBy<RawSkylistBlock> { it.defaultIndex }.thenBy { it.fileOrder })
        } else {
            blocks
        }

        val rows = orderedBlocks.map { block ->
            val primaryCat = block.catalogNumbers.firstOrNull().orEmpty()
            val primaryName = block.commonNames.firstOrNull().orEmpty()
            val displayLabel = when {
                primaryCat.isNotEmpty() && primaryName.isNotEmpty() &&
                        !primaryCat.equals(primaryName, ignoreCase = true) ->
                    "$primaryCat ($primaryName)"

                primaryCat.isNotEmpty() -> primaryCat
                else -> primaryName
            }
            val isAbellGalaxyCluster =
                block.catalogNumbers.any { GALAXY_CLUSTER_HINT_REGEX.containsMatchIn(it) } ||
                        block.commonNames.any { it.contains("galaxy cluster", ignoreCase = true) }
            val candidates = buildList {
                val seen = HashSet<String>()
                for (c in block.catalogNumbers) {
                    if (isAbellGalaxyCluster && ABELL_NUM_REGEX.matches(c)) continue
                    if (seen.add(c.lowercase())) add(c)
                }
                for (n in block.commonNames) {
                    if (seen.add(n.lowercase())) add(n)
                }
            }
            ParsedCsvRow(
                name = primaryName,
                designation = primaryCat,
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = candidates,
                objectIdType = block.objectIdType,
                displayLabel = displayLabel
            )
        }

        return ParsedCsvImport(format = CsvImportFormat.SINGLE_LIST, rows = rows)
    }

    /** Canonicalizes common-name alias lookup keys (`Mel 111` <-> `Melotte 111`, `V 1469 Aql` <-> `V1469 Aql`). */
    internal fun canonicalAliasKey(raw: String): String {
        val norm = VoiceSearchNormalizer.stripAccents(raw.trim())
            .replace(MULTI_SPACE_REGEX, " ")
            .lowercase()
        ALIAS_ABBREV_REGEX.matchEntire(norm)?.let { m ->
            val expanded = when (m.groupValues[1]) {
                "mel", "melotte" -> "melotte"
                "pal" -> "palomar"
                "ter" -> "terzan"
                else -> "trumpler"
            }
            return "$expanded ${m.groupValues[2]}"
        }
        GCVS_V_SPACE_REGEX.matchEntire(norm)?.let { m ->
            return "v${m.groupValues[1]}"
        }
        return norm
    }

    private fun normalizeSuperscripts(raw: String): String {
        if (raw.none { SUPERSCRIPTS.indexOf(it) >= 0 }) return raw
        return buildString(raw.length) {
            for (ch in raw) {
                val idx = SUPERSCRIPTS.indexOf(ch)
                append(if (idx >= 0) ('0' + idx) else ch)
            }
        }
    }

    private fun normalizeGreekToken(raw: String): String? = BAYER_BY_TOKEN[raw.lowercase()]

    private fun resolveGenitive(rawConstellation: String): String? {
        val norm = VoiceSearchNormalizer.stripAccents(rawConstellation.trim())
            .replace(MULTI_SPACE_REGEX, " ")
            .lowercase()
        return VoiceSearchNormalizer.constellationGenitiveByCodeOrName[norm]
            ?: VoiceSearchNormalizer.nominativeToGenitive[norm]
    }

    /**
     * Translates a SkySafari `CatalogNumber` or star designation into static `(catalogLabel, catalogEntry)`
     * pairs suitable for batched [CatalogDatabase.getObjectsByDesignations] lookup.
     */
    fun extractStaticLookupKeys(rawCandidate: String): List<Pair<String, String>> {
        val cleaned = normalizeSuperscripts(rawCandidate.trim()).replace(MULTI_SPACE_REGEX, " ")
        if (cleaned.isEmpty() || LYNGA_NAME_REGEX.matches(cleaned) || ACO_PREFIX_REGEX.matches(
                cleaned
            )
        ) {
            return emptyList()
        }

        SHARPLESS_SPACED_REGEX.matchEntire(cleaned)?.let { m ->
            val rawNum = m.groupValues[1]
            val num =
                if (rawNum.all { it.isDigit() }) rawNum.trimStart('0').ifEmpty { "0" } else rawNum
            return listOf("Sh2" to num)
        }

        HR_HIP_REGEX.matchEntire(cleaned)?.let { m ->
            return listOf(
                "Str" to "${m.groupValues[1].uppercase()} ${
                    m.groupValues[2].trimStart('0').ifEmpty { "0" }
                }"
            )
        }

        CatalogDatabase.parseCatalogDesignation(cleaned)?.let { pair ->
            return if (pair.first in CatalogDatabase.DYNAMIC_CATALOG_LABELS) emptyList() else listOf(
                pair
            )
        }

        val starResults = LinkedHashSet<Pair<String, String>>()
        fun addStarCandidates(text: String) {
            BAYER_OR_COMBINED_REGEX.matchEntire(text)?.let { m ->
                val flam = m.groupValues[1]
                val greek = normalizeGreekToken(m.groupValues[2])
                val num = m.groupValues[3]
                val gen = resolveGenitive(m.groupValues[4])
                if (greek != null && gen != null) {
                    starResults.add("Str" to if (num.isNotEmpty()) "$greek $num $gen" else "$greek $gen")
                    if (flam.isNotEmpty()) {
                        starResults.add("Str" to "${flam.trimStart('0').ifEmpty { "0" }} $gen")
                    }
                    return
                }
            }
            FLAMSTEED_REGEX.matchEntire(text)?.let { m ->
                val gen = resolveGenitive(m.groupValues[2]) ?: return
                starResults.add("Str" to "${m.groupValues[1].trimStart('0').ifEmpty { "0" }} $gen")
            }
        }

        addStarCandidates(cleaned)
        val withoutComp = cleaned.replace(COMPONENT_SUFFIX_REGEX, "")
        if (withoutComp != cleaned) addStarCandidates(withoutComp)
        return starResults.toList()
    }

    private fun formatNativeCatalogNumber(label: String, entry: String): String? = when (label) {
        "Col" -> "Cr $entry"
        "Sh2" -> "Sh 2-$entry"
        "Abl" -> "Abell $entry"
        in SKYSAFARI_NATIVE_LABELS -> "$label $entry"
        else -> null
    }

    private fun formatStrCatalogNumbers(entry: String): List<String> {
        if (entry.startsWith("HR ") || entry.startsWith("HIP ")) return listOf(entry)
        FLAMSTEED_REGEX.matchEntire(entry)?.let { m ->
            val code =
                GENITIVE_TO_CODE[VoiceSearchNormalizer.stripAccents(m.groupValues[2]).lowercase()]
            if (code != null) return listOf("${m.groupValues[1]} $code")
        }
        BAYER_OR_COMBINED_REGEX.matchEntire(entry)?.let { m ->
            if (m.groupValues[1].isNotEmpty()) return emptyList()
            val full = normalizeGreekToken(m.groupValues[2]) ?: return emptyList()
            val b3 = full.take(3)
            val num = m.groupValues[3]
            val code =
                GENITIVE_TO_CODE[VoiceSearchNormalizer.stripAccents(m.groupValues[4]).lowercase()]
                    ?: return emptyList()
            return if (num.isNotEmpty()) listOf(
                "$b3$num $code",
                "$b3 $num $code"
            ) else listOf("$b3 $code")
        }
        return emptyList()
    }

    private fun extractRecognizedCrossIds(commonName: String?): List<String> {
        if (commonName.isNullOrBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        for (rawPart in commonName.split(ALIAS_SPLIT_REGEX)) {
            val part = rawPart.trim()
            if (part.isEmpty()) continue
            if (!LYNGA_NAME_REGEX.matches(part)) {
                val native = CatalogDatabase.parseCatalogDesignation(part)
                    ?.let { [l, e] -> formatNativeCatalogNumber(l, e) }
                if (native != null) {
                    out.add(native)
                    continue
                }
            }
            MELOTTE_REGEX.matchEntire(part)?.let { m ->
                out.add("Mel ${m.groupValues[1]}")
                continue
            }
            if (RECOGNIZED_DSO_CROSS_ID_REGEX.matches(part)) {
                out.add(part)
                continue
            }
            GCVS_VAR_REGEX.matchEntire(part)?.let { m ->
                CODE_BY_LOWER[m.groupValues[2].lowercase()]?.let { constCode ->
                    out.add("${m.groupValues[1].replace(MULTI_SPACE_REGEX, "")} $constCode")
                }
                continue
            }
            SHORT_STELLAR_CROSS_ID_REGEX.matchEntire(part)?.let { m ->
                val constCode = CODE_BY_LOWER[m.groupValues[2].lowercase()] ?: return@let
                val prefix = m.groupValues[1].replace(MULTI_SPACE_REGEX, "")
                if (prefix.all { it.isDigit() }) {
                    out.add("$prefix $constCode")
                } else {
                    val letters = prefix.takeWhile { it.isLetter() }
                    val num = prefix.drop(letters.length).substringBefore('/')
                    normalizeGreekToken(letters)?.take(3)?.let { b3 ->
                        out.add(if (num.isNotEmpty()) "$b3$num $constCode" else "$b3 $constCode")
                    }
                }
            }
        }
        return out.toList()
    }

    fun buildSkylist(
        entries: List<ResolvedListEntry>,
        coLocatedLookup: (CatalogObject) -> List<CatalogObject>
    ): SkylistExportResult {
        val sb = StringBuilder("SkySafariObservingListVersion=3.0\nSortedBy=Default Order\n")
        var exportedCount = 0
        val skippedNames = mutableListOf<String>()

        for (entry in entries) {
            val obj = entry.catalogObject
            if (obj.catalogLabel == UserDatabase.CUSTOM_CATALOG_LABEL) {
                skippedNames.add(obj.displayName)
                continue
            }

            val objectIdType = when {
                obj.catalogLabel in CatalogDatabase.DYNAMIC_CATALOG_LABELS -> 1
                obj.objectType == "Star" || obj.objectType == "Multiple Star" -> 2
                else -> 4
            }

            val catNums = LinkedHashSet<String>()
            val commonNames = LinkedHashSet<String>()

            when {
                objectIdType == 1 -> when (obj.catalogLabel) {
                    "Asteroid" -> {
                        val strippedNum =
                            obj.catalogEntry.trimStart('0').ifEmpty { obj.catalogEntry }
                        val cname = obj.commonName?.trim().orEmpty()
                        if (strippedNum.all { it.isDigit() } && cname.isNotEmpty()) {
                            catNums.add("$strippedNum $cname")
                            commonNames.add(cname)
                        } else if (cname.isNotEmpty()) {
                            commonNames.add(cname)
                        } else {
                            catNums.add(strippedNum)
                        }
                    }

                    "Comet" -> {
                        val cometDes =
                            obj.commonName?.trim()?.takeIf { it.isNotEmpty() } ?: obj.catalogEntry
                        catNums.add(cometDes)
                        if (" (" in cometDes) {
                            cometDes.substringBefore(" (").trim().takeIf { it.isNotEmpty() }
                                ?.let { catNums.add(it) }
                        }
                        commonNames.add(cometDes)
                    }

                    else -> commonNames.add(obj.catalogEntry.trim())
                }

                obj.catalogLabel == "Str" -> {
                    catNums.addAll(formatStrCatalogNumbers(obj.catalogEntry))
                    if (!obj.commonName.isNullOrBlank() && !obj.isFakeCommonName) {
                        commonNames.add(obj.skyMapLabel)
                    }
                }

                else -> {
                    formatNativeCatalogNumber(
                        obj.catalogLabel,
                        obj.catalogEntry
                    )?.let { catNums.add(it) }
                    for (sib in coLocatedLookup(obj)) {
                        formatNativeCatalogNumber(
                            sib.catalogLabel,
                            sib.catalogEntry
                        )?.let { catNums.add(it) }
                    }
                    catNums.addAll(extractRecognizedCrossIds(obj.commonName))
                    if (!obj.commonName.isNullOrBlank() && !obj.isFakeCommonName) {
                        obj.skyMapLabel.takeIf { it.isNotBlank() && it !in catNums }
                            ?.let { commonNames.add(it) }
                    }
                }
            }

            if (objectIdType != 1 && catNums.isEmpty()) {
                skippedNames.add(
                    if (obj.displayName != obj.designation) "${obj.displayName} (${obj.designation})"
                    else obj.displayName
                )
                continue
            }

            sb.append("SkyObject=BeginObject\n\tObjectID=").append(objectIdType).append(",-1,-1\n")
            for (cn in catNums) sb.append("\tCatalogNumber=").append(cn).append('\n')
            for (name in commonNames) sb.append("\tCommonName=").append(name).append('\n')
            sb.append("\tDefaultIndex=").append(exportedCount++).append("\nEndObject=SkyObject\n")
        }

        return SkylistExportResult(sb.toString(), exportedCount, skippedNames)
    }
}
