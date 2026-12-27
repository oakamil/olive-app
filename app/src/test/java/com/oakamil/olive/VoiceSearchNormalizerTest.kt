// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSearchNormalizerTest {

    private fun sampleObj(
        id: Int,
        label: String,
        entry: String,
        commonName: String? = null,
        constellation: String? = null,
        magnitude: Double? = 4.0
    ) = CatalogObject(
        id = id,
        catalogLabel = label,
        catalogEntry = entry,
        ra = 10.0,
        dec = 20.0,
        constellation = constellation,
        objectType = if (label == "Str") "Star" else "Nebula",
        broadCategory = if (label == "Str") "Star" else "Nebula",
        magnitude = magnitude,
        surfaceBrightness = null,
        angularSize = null,
        commonName = commonName,
        description = null,
        copyright = null
    )

    @Test
    fun stripsPunctuationAndNormalizesCurlyApostrophes() {
        assertEquals("Andromeda", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Andromeda."))
        assertEquals(
            "Cat's Eye",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Cat\u2019s Eye")
        )
        assertEquals(
            "Orion's Belt",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("  Orion\u2019s Belt? ")
        )
        assertEquals(
            "Bode's Galaxy",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Bode\u2018s Galaxy!")
        )
        assertEquals("", VoiceSearchNormalizer.normalizeSpokenSearchQuery("   ...  "))
    }

    @Test
    fun normalizesCatalogPrefixesCommasAndHomophones() {
        assertEquals("NGC7000", VoiceSearchNormalizer.normalizeSpokenSearchQuery("NGC 7,000"))
        assertEquals("NGC224", VoiceSearchNormalizer.normalizeSpokenSearchQuery("N.G.C. 224"))
        assertEquals("NGC869", VoiceSearchNormalizer.normalizeSpokenSearchQuery("N G C 869"))
        assertEquals("IC434", VoiceSearchNormalizer.normalizeSpokenSearchQuery("I.C. 434"))
        assertEquals("Lynga 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Lynga five"))
        assertEquals("Lynga 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Lynga5"))
        assertEquals("Lynga 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("linga five"))
        assertEquals("Lynga 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lingaa 5"))
        assertEquals("Lynga", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lingaa"))
        assertEquals("Lyn 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Lyn five"))
        assertEquals("Lyn 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lynn 5"))
        assertEquals("Lyn 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lynne, five"))
        assertEquals("Lyn 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lin 5"))
        assertEquals("Lyn", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lynn"))
        assertEquals("Lyn", VoiceSearchNormalizer.normalizeSpokenSearchQuery("lynne"))
        assertEquals("Lynga", VoiceSearchNormalizer.normalizeSpokenSearchQuery("linga"))
        assertEquals("vdB 139", VoiceSearchNormalizer.normalizeSpokenSearchQuery("V.D.B. 139"))
        assertEquals("vdB 36", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Vandenberg thirty six"))
        assertEquals("vdB-Hagen 4", VoiceSearchNormalizer.normalizeSpokenSearchQuery("vdB-Hagen 4"))
        assertEquals("HCG 92", VoiceSearchNormalizer.normalizeSpokenSearchQuery("H.C.G. 92"))
        assertEquals("HCG 92", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Hixon ninety two"))
        assertEquals("RCW 38", VoiceSearchNormalizer.normalizeSpokenSearchQuery("R C W 38"))
        assertEquals("Gum 29", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Gum twenty nine"))
        assertEquals("Palomar 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Palomar five"))
        assertEquals("Palomar 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Pal 5"))
        assertEquals("Terzan 5", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Tarzan five"))
        assertEquals("IC434", VoiceSearchNormalizer.normalizeSpokenSearchQuery("I see 434"))
        assertEquals("M31", VoiceSearchNormalizer.normalizeSpokenSearchQuery("em 31"))
        assertEquals("M31", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Messiah 31"))
        assertEquals("M42", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Messy a 42"))
        assertEquals("M31", VoiceSearchNormalizer.normalizeSpokenSearchQuery("M. 31"))
        assertEquals("M31", VoiceSearchNormalizer.normalizeSpokenSearchQuery("M31."))
        assertEquals("M42", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Messier 42"))
        assertEquals("C14", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Caldwell 14"))
        assertEquals("C14", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Coldwell 14"))
        assertEquals("B 33", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Barnard 33"))
        assertEquals("B 33", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Bernard 33"))
        assertEquals("Abl 39", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Able 39"))
        assertEquals("Sh2 155", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharpless 2 155"))
        assertEquals("Sh2 155", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharpless 2-155"))
        assertEquals("Sh2 155", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharp less 155"))
        assertEquals(
            "Sh2 155",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharp less 2 155")
        )
        assertEquals(
            "Sh2 155",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharp list 2-155")
        )
        assertEquals("Sh2", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharp less 2"))
        assertEquals("Sh2 240", VoiceSearchNormalizer.normalizeSpokenSearchQuery("S.H. 2 240"))
        assertEquals("Sh2 240", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharpless 240"))
        assertEquals("Sh2 25", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sh 25"))
        assertEquals("Sh2", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Sharpless 2"))
        assertEquals("Ta2 39", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Taas 2 39"))
        assertEquals("Ta2 21", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Taas 21"))

        // Bare and numbered catalog name misrecognitions
        assertEquals("Sharpless", VoiceSearchNormalizer.normalizeSpokenSearchQuery("sharples"))
        assertEquals("Sharpless", VoiceSearchNormalizer.normalizeSpokenSearchQuery("sharp less"))
        assertEquals("Sh2 155", VoiceSearchNormalizer.normalizeSpokenSearchQuery("sharples 155"))
        assertEquals("Abell", VoiceSearchNormalizer.normalizeSpokenSearchQuery("abel"))
        assertEquals("Abell", VoiceSearchNormalizer.normalizeSpokenSearchQuery("adele"))
        assertEquals("Abell", VoiceSearchNormalizer.normalizeSpokenSearchQuery("a bell"))
        assertEquals("Abl 39", VoiceSearchNormalizer.normalizeSpokenSearchQuery("adele 39"))
        assertEquals(
            "Abl 39",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("a bell thirty nine")
        )
        assertEquals("Collinder", VoiceSearchNormalizer.normalizeSpokenSearchQuery("colander"))
        assertEquals("Col399", VoiceSearchNormalizer.normalizeSpokenSearchQuery("colander 399"))
        assertEquals(
            "RASC Doubles",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("brass doubles")
        )
        assertEquals("RDS 2", VoiceSearchNormalizer.normalizeSpokenSearchQuery("brass doubles 2"))
        assertEquals(
            "RDS 21",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("RASC Doubles twenty one")
        )
        assertEquals(
            "SAC Doubles",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("sack doubles")
        )
        assertEquals("Harris", VoiceSearchNormalizer.normalizeSpokenSearchQuery("haris"))
    }

    @Test
    fun normalizesSpokenCatalogNumbersIncludingChunkedForms() {
        assertEquals("M31", VoiceSearchNormalizer.normalizeSpokenSearchQuery("M thirty one"))
        assertEquals("M42", VoiceSearchNormalizer.normalizeSpokenSearchQuery("Messier forty two"))
        assertEquals("M104", VoiceSearchNormalizer.normalizeSpokenSearchQuery("M one oh four"))
        assertEquals(
            "NGC224",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("NGC two twenty four")
        )
        assertEquals(
            "NGC224",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("NGC two hundred twenty four")
        )
        assertEquals(
            "NGC204",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("NGC two hundred and four")
        )
        assertEquals(
            "NGC7000",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("NGC seven thousand")
        )
        assertEquals(
            "NGC2244",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("NGC twenty two forty four")
        )
        assertEquals(
            "IC434",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("I see four thirty four")
        )
        assertEquals("M31", VoiceSearchNormalizer.normalizeSpokenSearchQuery("em thirty-one"))
        assertEquals("M104", VoiceSearchNormalizer.normalizeSpokenSearchQuery("M 1 0 4"))
    }

    @Test
    fun normalizesBayerAndFlamsteedStarNamesSafelyAcrossPartialAndFinalTranscripts() {
        assertEquals(
            "Alpha Cygni",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Cygnus")
        )
        assertEquals(
            "Alpha Cygni",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Sydney", isFinal = true)
        )
        assertEquals(
            "61 Cygni",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("61 Sydney", isFinal = true)
        )
        assertEquals(
            "Epsilon Lyrae",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Epsilon Liar", isFinal = true)
        )
        assertEquals(
            "Alpha Boötis",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Bootis", isFinal = false)
        )
        assertEquals(
            "Alpha Boötis",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Booties", isFinal = true)
        )
        assertEquals(
            "Pi Orionis",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("pie Orion", isFinal = true)
        )
        assertEquals(
            "Beta 1 Cygni",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Beta 1 Cyngi", isFinal = true)
        )

        // Partial transcripts and English homophone false-positives must stay untouched
        assertEquals(
            "Alpha Sydney",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Sydney", isFinal = false)
        )
        assertEquals(
            "Alpha Corona",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Corona", isFinal = false)
        )
        assertEquals(
            "Alpha Corona",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Alpha Corona", isFinal = true)
        )
        assertEquals(
            "New Comet",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("New Comet", isFinal = true)
        )
        assertEquals(
            "pie Orion",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("pie Orion", isFinal = false)
        )
    }

    @Test
    fun preservesNormalNamesAndNonNumericPhrases() {
        assertEquals(
            "Seven Sisters",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Seven Sisters")
        )
        assertEquals(
            "Double Cluster",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Double Cluster")
        )
        assertEquals("I see stars", VoiceSearchNormalizer.normalizeSpokenSearchQuery("I see stars"))
        assertEquals("em stars", VoiceSearchNormalizer.normalizeSpokenSearchQuery("em stars"))
        assertEquals(
            "Barnard's Star",
            VoiceSearchNormalizer.normalizeSpokenSearchQuery("Barnard\u2019s Star")
        )
        assertEquals("H-alpha", VoiceSearchNormalizer.normalizeSpokenSearchQuery("H-alpha"))
    }

    @Test
    fun all88ConstellationsHaveGenitivesAndBiasPhrasesPreserveGenitivePriming() {
        assertEquals(88, ConstellationData.CONSTELLATIONS.size)
        assertTrue(ConstellationData.CONSTELLATIONS.all { it.genitive.isNotBlank() })
        val byCode = ConstellationData.CONSTELLATIONS.associateBy { it.code }
        assertEquals("Cygni", byCode.getValue("Cyg").genitive)
        assertEquals("Boötis", byCode.getValue("Boo").genitive)
        assertEquals("Comae Berenices", byCode.getValue("Com").genitive)
        assertEquals("Pyxidis", byCode.getValue("Pyx").genitive)
        assertEquals("Trianguli Australis", byCode.getValue("TrA").genitive)

        // Even with 100 context names, the 15-item context cap preserves OOV genitives & stars
        val noisyContext = (1..100).map { "Context Nebula $it" }
        val phrases = VoiceSearchNormalizer.buildBiasPhrases(
            contextNames = noisyContext,
            maxCount = VoiceDictationOptions.MAX_BIAS_PHRASES
        )
        assertEquals(VoiceDictationOptions.MAX_BIAS_PHRASES, phrases.size)
        assertTrue("Cygni" in phrases)
        assertTrue("Tauri" in phrases)
        assertTrue("Boötis" in phrases)
        assertTrue("Maia" in phrases)
        assertTrue("Palomar" in phrases)
        assertTrue("Terzan" in phrases)
        assertTrue("van den Bergh" in phrases)
        assertTrue("Albireo" in phrases)
        assertTrue("Betelgeuse" in phrases)
        assertTrue("Orion Nebula" in VoiceSearchNormalizer.buildBiasPhrases())
    }

    @Test
    fun sqlSearchSelectionSupportsSpaceCollapsedCommonNameAndMultiTermOrExpansion() {
        val [spacedSql, spacedArgs] = CatalogDatabase.buildSearchSelectionSql(
            searchQuery = "Ma i a",
            catalogFilter = null,
            magLimit = null,
            includeNullMagnitude = true,
            typeFilters = null,
            starFilter = null,
            visibilityFilter = "All Objects",
            lat = null,
            lon = null,
            targetRa = null,
            targetDec = null,
            maxDistanceDegrees = null
        )
        assertTrue(spacedSql.contains("REPLACE(common_name, ' ', '') LIKE ?"))
        assertTrue("%Maia%" in spacedArgs)

        val [singleWordSql, _] = CatalogDatabase.buildSearchSelectionSql(
            searchQuery = "Maia",
            catalogFilter = null,
            magLimit = null,
            includeNullMagnitude = true,
            typeFilters = null,
            starFilter = null,
            visibilityFilter = "All Objects",
            lat = null,
            lon = null,
            targetRa = null,
            targetDec = null,
            maxDistanceDegrees = null,
            extraTerms = listOf("Mizar")
        )
        assertFalse(singleWordSql.contains("REPLACE(common_name, ' ', '')"))
        assertTrue(singleWordSql.contains(" OR (catalog_label || ' ' || catalog_entry LIKE ?"))
    }

    @Test
    fun matchesCatalogObjectSupportsSpaceCollapsedAndAccentStrippedMatches() {
        val maia = sampleObj(1, "Str", "20 Tauri", commonName = "Maia", constellation = "Tau")
        val arcturus =
            sampleObj(2, "Str", "Alpha Boötis", commonName = "Arcturus", constellation = "Boo")
        val m31 = sampleObj(3, "M", "31", commonName = "Andromeda Galaxy", constellation = "And")
        val sh2 = sampleObj(4, "Sh2", "155", commonName = "Cave Nebula", constellation = "Cep")

        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(maia, "Ma i a"))
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(maia, "M a i a"))
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(arcturus, "Bootis"))
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(arcturus, "Alpha Bootis"))
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(m31, "M31"))
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(m31, "Messier 31"))
        assertTrue(
            VoiceSearchNormalizer.matchesCatalogObject(
                m31,
                "dust lane",
                notePreview = "Clear dust lane visible"
            )
        )
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(sh2, "Sh2 155"))
        assertTrue(VoiceSearchNormalizer.matchesCatalogObject(sh2, "Sharpless 155"))
        assertFalse(VoiceSearchNormalizer.matchesCatalogObject(m31, "M42"))
    }

    @Test
    fun expandSearchTermsAndRelevanceTierRankPhoneticAndLexicalMatchesCleanly() {
        val vocab = FuzzySearchVocabulary.fromCommonNames(
            listOf(
                "Maia", "Maia nebula", "Mayall II", "Mayall IV",
                "Albireo", "Beta Cyg / Albireo", "Betelgeuse", "Pleiades",
                "Merope", "Arcturus", "Sirius", "Vega", "Mizar", "Izar",
                "Al Minliar al Asad", "Great Nebula in Orion", "Orion's Belt",
                "Fomalhaut", "Procyon", "Sadr", "Deneb", "Seginus",
                "Aldebaran", "Áldu", "Uñallamacha", "Dhanuśarāgra",
                "ST And", "X Cnc"
            )
        )

        fun termsFor(q: String) = VoiceSearchNormalizer.expandSearchTerms(q, vocab).map { it.term }

        // Phonetic ASR sound-alikes + lexical keyboard typos/transpositions
        assertEquals(listOf("Maia"), termsFor("Maya"))
        assertTrue(termsFor("Maia").isEmpty())
        assertTrue(termsFor("Ma i a").isEmpty())
        assertEquals("Cygni", termsFor("Sydney").first())
        assertTrue(VoiceSearchNormalizer.fuzzyScore("Sydney", "Cygni") < 0.36)
        assertTrue("Abell" in termsFor("adele"))
        assertTrue("Deneb" in termsFor("Denep"))
        assertEquals("Persei", termsFor("Percy").first())
        assertEquals(listOf("Cygni"), termsFor("Cyngi"))
        assertTrue("Cygni" in termsFor("Cygnus"))
        assertTrue("Lyra" in termsFor("Liar") || "Lyrae" in termsFor("Liar"))
        assertEquals(listOf("Albireo"), termsFor("Alberio"))
        assertEquals(listOf("Albireo"), termsFor("Al barrio"))
        assertEquals(listOf("Betelgeuse"), termsFor("Beetlejuice"))
        assertEquals(listOf("Betelgeuse"), termsFor("Betelguese"))
        assertEquals(listOf("Pleiades"), termsFor("Play a dees"))
        assertEquals(listOf("Merope"), termsFor("May rope"))
        assertTrue("Aurigae" in termsFor("Origami"))
        assertEquals(listOf("Arcturus"), termsFor("Ark tourists"))
        assertTrue("Vega" in termsFor("Bega"))
        assertEquals(listOf("Sirius"), termsFor("Sirus"))
        assertTrue("Boötis" in termsFor("Bootis"))
        assertEquals(listOf("Alpha Cygni"), termsFor("Alpha Cyngi"))
        assertEquals(listOf("61 Cygni"), termsFor("61 Cyngi"))
        assertEquals(listOf("Alpha Boötis"), termsFor("ALPHA BOÖTIS"))
        assertEquals(listOf("Orion"), termsFor("Orian"))
        assertEquals(listOf("Collinder"), termsFor("colander"))
        assertEquals(listOf("Abell"), termsFor("able"))
        assertEquals(listOf("RASC Doubles"), termsFor("brass doubles"))

        // Multi-word & spaced catalog aliases in CatalogDatabase
        assertEquals("Sh2", CatalogDatabase.resolveCatalogLabelAlias("sharples"))
        assertEquals("Sh2", CatalogDatabase.resolveCatalogLabelAlias("sharp less"))
        assertEquals("Abl", CatalogDatabase.resolveCatalogLabelAlias("abel"))
        assertEquals("Abl", CatalogDatabase.resolveCatalogLabelAlias("a bell"))
        assertEquals("Col", CatalogDatabase.resolveCatalogLabelAlias("Collinder"))
        assertEquals("RDS", CatalogDatabase.resolveCatalogLabelAlias("RASC Doubles"))
        assertEquals(CatalogDatabase.parseCatalogDesignation("RASC Doubles 2"), "RDS" to "2")
        assertEquals(CatalogDatabase.parseCatalogDesignation("a bell 39"), "Abl" to "39")

        // Already-canonical Bayer/catalog queries, prefix typing ("Plei"), and negative guards return no noisy expansions
        assertTrue(termsFor("Pi Orionis").isEmpty())
        assertTrue(termsFor("Alpha Boötis").isEmpty())
        assertTrue(termsFor("RASC Doubles").isEmpty())
        assertTrue(termsFor("Sharpless").isEmpty())
        assertTrue(termsFor("Abell").isEmpty())
        assertTrue(termsFor("Collinder").isEmpty())
        assertTrue(termsFor("Plei").isEmpty())
        assertTrue(termsFor("NGC").isEmpty())
        assertTrue(termsFor("Nebula").isEmpty())
        assertTrue(termsFor("Abell 999").isEmpty())
        assertTrue(termsFor("NGC 9999").isEmpty())
        assertTrue(termsFor("M999").isEmpty())
        assertTrue(termsFor("zzzzzz").isEmpty())
        assertTrue(termsFor("ab").isEmpty())
        assertFalse(VoiceSearchNormalizer.shouldRankByRelevance("M", emptyList()))
        assertFalse(VoiceSearchNormalizer.shouldRankByRelevance("NGC", emptyList()))
        assertFalse(VoiceSearchNormalizer.shouldRankByRelevance("Sh2", emptyList()))
        assertFalse(VoiceSearchNormalizer.shouldRankByRelevance("Nebula", emptyList()))
        assertTrue(VoiceSearchNormalizer.shouldRankByRelevance("M31", emptyList()))
        assertTrue(VoiceSearchNormalizer.shouldRankByRelevance("IC434", emptyList()))
        assertTrue(VoiceSearchNormalizer.shouldRankByRelevance("Sh2 155", emptyList()))
        assertTrue(VoiceSearchNormalizer.shouldRankByRelevance("Maia", emptyList()))

        // Tier ordering: "Maya" places Maia (Tier 0) ahead of Mayall II (Tier 1)
        val mayaExtra = VoiceSearchNormalizer.expandSearchTerms("Maya", vocab)
        val maiaObj = sampleObj(1, "Str", "20 Tauri", commonName = "Maia")
        val mayallObj = sampleObj(2, "EGC", "8", commonName = "Mayall II")
        assertTrue(
            VoiceSearchNormalizer.relevanceTier(maiaObj, "Maya", mayaExtra) <
                    VoiceSearchNormalizer.relevanceTier(mayallObj, "Maya", mayaExtra)
        )

        // Tier ordering: "Liar" places Vega/Lyrae (Tier 1) ahead of interior Minliar (Tier 2)
        val liarExtra = VoiceSearchNormalizer.expandSearchTerms("Liar", vocab)
        val vegaObj = sampleObj(3, "Str", "Alpha Lyrae", commonName = "Vega")
        val minliarObj = sampleObj(4, "Str", "Kappa Leonis", commonName = "Al Minliar al Asad")
        assertTrue(
            VoiceSearchNormalizer.relevanceTier(vegaObj, "Liar", liarExtra) <
                    VoiceSearchNormalizer.relevanceTier(minliarObj, "Liar", liarExtra)
        )

        // Tier ordering: "Mizar" keeps exact Mizar (Tier 0) ahead of close neighbor Izar (Tier 1)
        val mizarExtra = VoiceSearchNormalizer.expandSearchTerms("Mizar", vocab)
        val mizarObj = sampleObj(5, "Str", "Zeta Ursae Majoris", commonName = "Mizar")
        val izarObj = sampleObj(6, "Str", "Epsilon Boötis", commonName = "Izar")
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(mizarObj, "Mizar", mizarExtra))
        assertEquals(1, VoiceSearchNormalizer.relevanceTier(izarObj, "Mizar", mizarExtra))

        // Numeric Flamsteed "61 Cyngi" puts 61 Cygni at Tier 0 without falsely promoting Beta 1 Cygni
        val flamsteedExtra = VoiceSearchNormalizer.expandSearchTerms("61 Cyngi", vocab)
        val c61 = sampleObj(7, "Str", "61 Cygni")
        val beta1Cyg = sampleObj(8, "Str", "Beta 1 Cygni", commonName = "Albireo")
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(c61, "61 Cyngi", flamsteedExtra))
        assertEquals(3, VoiceSearchNormalizer.relevanceTier(beta1Cyg, "61 Cyngi", flamsteedExtra))

        // Dual Lynga N + Lyn N Tier-0 ranking (spaced and compact) and numbered cluster exact matching
        val lyn5 = sampleObj(9, "Lyn", "5", commonName = "Blanco 1")
        val lyn653 = sampleObj(10, "Lyn", "653", commonName = "Lynga 5")
        val berkeley5 = sampleObj(11, "Lyn", "53", commonName = "Berkeley 5")
        val berkeley58 = sampleObj(12, "Lyn", "1", commonName = "Berkeley 58")
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(lyn5, "Lynga 5", emptyList()))
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(lyn653, "Lynga 5", emptyList()))
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(lyn5, "Lynga5", emptyList()))
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(lyn653, "Lynga5", emptyList()))
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(berkeley5, "Berkeley 5", emptyList()))
        assertEquals(2, VoiceSearchNormalizer.relevanceTier(berkeley58, "Berkeley 5", emptyList()))
        val rcw12 = sampleObj(15, "RCW", "12", commonName = "Gum 7")
        val rcw146 = sampleObj(16, "RCW", "146", commonName = "Lagoon Nebula / Gum 72 / Gum 75")
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(rcw12, "Gum 7", emptyList()))
        assertEquals(2, VoiceSearchNormalizer.relevanceTier(rcw146, "Gum 7", emptyList()))

        // Non-ASCII IAU star names match exact ASCII and partial ASCII prefixes (including 'ś' and 'ā') without demoting Aldebaran
        assertEquals(listOf("Áldu"), termsFor("Aldu"))
        assertTrue("Uñallamacha" in termsFor("Unall"))
        assertTrue("Dhanuśarāgra" in termsFor("Dhanus"))
        assertEquals(listOf("Dhanuśarāgra"), termsFor("Dhanusaragra"))
        val aldExtra = VoiceSearchNormalizer.expandSearchTerms("Ald", vocab)
        val aldebaran =
            sampleObj(13, "Str", "Alpha Tauri", commonName = "Aldebaran", magnitude = 0.85)
        val aldu = sampleObj(14, "Str", "Epsilon Persei", commonName = "Áldu", magnitude = 2.89)
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(aldebaran, "Ald", aldExtra))
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(aldu, "Ald", aldExtra))
    }

    @Test
    fun inMemoryObjectVocabularyRanksObservingListCloseMatchesWithoutDigitFalsePositives() {
        val listObjects = listOf(
            sampleObj(1, "M", "45", commonName = "Pleiades", constellation = "Tau"),
            sampleObj(2, "Str", "20 Tauri", commonName = "Maia", constellation = "Tau"),
            sampleObj(3, "Str", "Beta 1 Cygni", commonName = "Albireo", constellation = "Cyg"),
            sampleObj(4, "NGC", "7000", commonName = "North America Nebula", constellation = "Cyg"),
            sampleObj(5, "Sh2", "155", commonName = "Cave Nebula", constellation = "Cep"),
            sampleObj(6, "Abl", "39", constellation = "Her"),
            sampleObj(7, "Col", "399", commonName = "Coathanger", constellation = "Vul"),
            sampleObj(8, "RDS", "2", commonName = "Phi Tau", constellation = "Tau")
        )
        val listVocab = FuzzySearchVocabulary.fromObjects(listObjects)

        val mayaTerms = VoiceSearchNormalizer.expandSearchTerms("Maya", listVocab)
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(listObjects[1], "Maya", mayaTerms))

        val sydneyTerms = VoiceSearchNormalizer.expandSearchTerms("Sydney", listVocab)
        assertTrue(VoiceSearchNormalizer.relevanceTier(listObjects[2], "Sydney", sydneyTerms) < 3)

        assertEquals(
            0,
            VoiceSearchNormalizer.relevanceTier(listObjects[4], "sharples", emptyList())
        )
        assertEquals(0, VoiceSearchNormalizer.relevanceTier(listObjects[5], "a bell", emptyList()))
        val colanderTerms = VoiceSearchNormalizer.expandSearchTerms("colander", listVocab)
        assertEquals(
            0,
            VoiceSearchNormalizer.relevanceTier(listObjects[6], "colander", colanderTerms)
        )
        val brassTerms = VoiceSearchNormalizer.expandSearchTerms("brass doubles", listVocab)
        assertTrue(
            VoiceSearchNormalizer.relevanceTier(
                listObjects[7],
                "brass doubles",
                brassTerms
            ) < 3
        )

        val ngcTerms = VoiceSearchNormalizer.expandSearchTerms("NGC 9999", listVocab)
        assertTrue(ngcTerms.isEmpty())
        assertTrue(listObjects.all {
            VoiceSearchNormalizer.relevanceTier(
                it,
                "NGC 9999",
                ngcTerms
            ) == 3
        })
    }
}
