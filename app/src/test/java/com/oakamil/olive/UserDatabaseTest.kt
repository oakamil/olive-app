// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class UserDatabaseTest {

    @Test
    fun observingNightGroupsEveningAndEarlyMorningTogether() {
        val tz = TimeZone.UTC
        val eveningMs = LocalDateTime(2026, 11, 20, 22, 30).toInstant(tz).toEpochMilliseconds()
        val afterMidnightMs = LocalDateTime(2026, 11, 21, 2, 15).toInstant(tz).toEpochMilliseconds()
        val nextAfternoonMs = LocalDateTime(2026, 11, 21, 13, 0).toInstant(tz).toEpochMilliseconds()

        assertEquals("2026-11-20", UserDatabase.computeObservingNightKey(eveningMs, tz))
        assertEquals("2026-11-20", UserDatabase.computeObservingNightKey(afterMidnightMs, tz))
        assertEquals("2026-11-21", UserDatabase.computeObservingNightKey(nextAfternoonMs, tz))
    }

    @Test
    fun observingNightHandlesDstNoonTransitionsAccurately() {
        val laTz = TimeZone.of("America/Los_Angeles")
        // Spring forward day (2026-03-08): 11:30 AM -> previous night, 12:30 PM -> current night
        val springBeforeNoon =
            LocalDateTime(2026, 3, 8, 11, 30).toInstant(laTz).toEpochMilliseconds()
        val springAfterNoon =
            LocalDateTime(2026, 3, 8, 12, 30).toInstant(laTz).toEpochMilliseconds()
        assertEquals("2026-03-07", UserDatabase.computeObservingNightKey(springBeforeNoon, laTz))
        assertEquals("2026-03-08", UserDatabase.computeObservingNightKey(springAfterNoon, laTz))

        // Fall back day (2026-11-01): 11:30 AM -> previous night, 12:30 PM -> current night
        val fallBeforeNoon =
            LocalDateTime(2026, 11, 1, 11, 30).toInstant(laTz).toEpochMilliseconds()
        val fallAfterNoon = LocalDateTime(2026, 11, 1, 12, 30).toInstant(laTz).toEpochMilliseconds()
        assertEquals("2026-10-31", UserDatabase.computeObservingNightKey(fallBeforeNoon, laTz))
        assertEquals("2026-11-01", UserDatabase.computeObservingNightKey(fallAfterNoon, laTz))
    }

    @Test
    fun filterObservationsMatchesStrictlyCoLocatedAliasesOnly() {
        val m31Ref = TargetRef("M", "31", "Andromeda Galaxy", "Galaxy", 10.6847, 41.2687)
        val ngc224 = CatalogObject(
            id = 224,
            catalogLabel = "NGC",
            catalogEntry = "224",
            ra = 10.6847,
            dec = 41.2687,
            constellation = "And",
            objectType = "Galaxy",
            broadCategory = "Galaxy",
            magnitude = 3.4,
            surfaceBrightness = null,
            angularSize = null,
            commonName = "Andromeda Galaxy",
            description = null,
            copyright = null
        )
        val obsNgc224 = ObservationRecord(
            id = 1L,
            catalogLabel = "NGC",
            catalogEntry = "224",
            targetName = "NGC224",
            objectType = "Galaxy",
            raDeg = 10.6847,
            decDeg = 41.2687,
            observedAtMs = 1000L,
            observingNight = "2026-11-20",
            latDeg = 37.0,
            lonDeg = -122.0,
            altDeg = 45.0,
            azDeg = 120.0,
            notes = "Dust lanes visible"
        )
        val obsJupiterAtSameCoord = ObservationRecord(
            id = 2L,
            catalogLabel = "Planet",
            catalogEntry = "Jupiter",
            targetName = "Jupiter",
            objectType = "Planet",
            raDeg = 10.6847,
            decDeg = 41.2687,
            observedAtMs = 2000L,
            observingNight = "2026-11-20",
            latDeg = 37.0,
            lonDeg = -122.0,
            altDeg = 45.0,
            azDeg = 120.0,
            notes = "Cloud belts"
        )
        val obsNearbyDifferentStar = ObservationRecord(
            id = 3L,
            catalogLabel = "Str",
            catalogEntry = "NearbyStar",
            targetName = "NearbyStar",
            objectType = "Star",
            raDeg = 10.6850,
            decDeg = 41.2690,
            observedAtMs = 3000L,
            observingNight = "2026-11-20",
            latDeg = 37.0,
            lonDeg = -122.0,
            altDeg = 45.0,
            azDeg = 120.0,
            notes = "Foreground star"
        )

        val matched = UserDatabase.filterObservationsForTarget(
            allObservations = listOf(obsNgc224, obsJupiterAtSameCoord, obsNearbyDifferentStar),
            target = m31Ref,
            coLocated = listOf(ngc224)
        )
        assertEquals(1, matched.size)
        assertEquals(1L, matched.first().id)

        val observedKeys = setOf(obsNgc224.objectKey)
        val staticCoLocatedKeys = setOf(
            StaticCoLocatedKey(obsNgc224.raDeg, obsNgc224.decDeg, obsNgc224.objectType)
        )
        val m31CatalogObj = ngc224.copy(id = 31, catalogLabel = "M", catalogEntry = "31")
        val differentTypeSameCoord =
            ngc224.copy(id = 999, catalogLabel = "Str", catalogEntry = "X", objectType = "Star")
        val nearbyDifferentGalaxy =
            ngc224.copy(id = 998, catalogLabel = "NGC", catalogEntry = "225", ra = 10.6850)
        assertTrue(
            UserDatabase.matchesObservedSet(
                m31CatalogObj,
                observedKeys,
                staticCoLocatedKeys
            )
        )
        assertFalse(
            UserDatabase.matchesObservedSet(
                differentTypeSameCoord,
                observedKeys,
                staticCoLocatedKeys
            )
        )
        assertFalse(
            UserDatabase.matchesObservedSet(
                nearbyDifferentGalaxy,
                observedKeys,
                staticCoLocatedKeys
            )
        )
    }

    @Test
    fun textFieldCursorInsertAndBackspaceEditAtSelection() {
        val initial = TextFieldValue("Faint 13mm Nagler", TextRange(6, 8))
        val replaced = initial.insertTextAtCursor("9")
        assertEquals("Faint 9mm Nagler", replaced.text)
        assertEquals(TextRange(7), replaced.selection)

        val deleted = replaced.backspaceAtCursor()
        assertEquals("Faint mm Nagler", deleted.text)
        assertEquals(TextRange(6), deleted.selection)
        assertTrue(TextFieldValue("", TextRange(0)).backspaceAtCursor().text.isEmpty())
    }

    @Test
    fun csvExportUnifiesDesignationIncludesJ2000AndEscapesFields() {
        val obs = ObservationRecord(
            id = 1L,
            catalogLabel = "M",
            catalogEntry = "42",
            targetName = "Orion Nebula",
            objectType = "Nebula",
            raDeg = 83.8221,
            decDeg = -5.3911,
            observedAtMs = LocalDateTime(2026, 11, 20, 22, 30).toInstant(TimeZone.UTC)
                .toEpochMilliseconds(),
            observingNight = "2026-11-20",
            latDeg = 37.24,
            lonDeg = -121.88,
            altDeg = 45.2,
            azDeg = 140.5,
            notes = "Trapezium \"crisp\", bright wings\nO-III helped"
        )
        val obsJupiter = ObservationRecord(
            id = 2L,
            catalogLabel = "Planet",
            catalogEntry = "Jupiter",
            targetName = "Jupiter",
            objectType = "Planet",
            raDeg = 100.0,
            decDeg = 20.0,
            observedAtMs = LocalDateTime(2026, 11, 20, 23, 0).toInstant(TimeZone.UTC)
                .toEpochMilliseconds(),
            observingNight = "2026-11-20",
            latDeg = 37.24,
            lonDeg = -121.88,
            altDeg = 55.0,
            azDeg = 160.0,
            notes = "GRS visible"
        )
        val csv = UserDatabase.buildObservationsCsv(listOf(obs, obsJupiter))
        assertTrue(csv.contains("Timestamp (UTC),Observing Night,Object,Designation,Type,RA (J2000 deg),Dec (J2000 deg)"))
        assertTrue(csv.contains("2026-11-20T22:30:00Z,2026-11-20,Orion Nebula,M42,Nebula"))
        assertTrue(csv.contains("2026-11-20T23:00:00Z,2026-11-20,Jupiter,Jupiter,Planet"))
        assertTrue(csv.contains("\"Trapezium \"\"crisp\"\", bright wings\nO-III helped\""))
        assertEquals(
            "Spring_Galaxies_2026",
            UserDatabase.sanitizeExportFileName("Spring Galaxies / 2026!")
        )

        val m42Obj = CatalogObject(
            id = 42,
            catalogLabel = "M",
            catalogEntry = "42",
            ra = 83.8221,
            dec = -5.3911,
            constellation = "Orion",
            objectType = "Nebula",
            broadCategory = "Nebula",
            magnitude = 4.0,
            surfaceBrightness = null,
            angularSize = "85' × 60'",
            commonName = "Orion Nebula",
            description = null,
            copyright = null
        )
        val listCsv = UserDatabase.buildManualListCsv(listOf(ResolvedListEntry(m42Obj)))
        assertTrue(listCsv.startsWith("Name,Designation,Type,RA (J2000 deg),Dec (J2000 deg),Magnitude,Angular Size,Constellation"))
        assertTrue(listCsv.contains("Orion Nebula,M42,Nebula,83.82210,-5.39110,4.00"))
        assertEquals("observing_list", UserDatabase.sanitizeExportFileName("."))
        assertEquals("observing_list", UserDatabase.sanitizeExportFileName(".."))
        assertTrue(UserDatabase.sanitizeExportFileName("A".repeat(250)).length <= 100)
        assertEquals("'- faint core", UserDatabase.escapeCsvField("- faint core"))
        assertEquals("'=1+1", UserDatabase.escapeCsvField("=1+1"))
        assertEquals("'+SUM(A1)", UserDatabase.escapeCsvField("+SUM(A1)"))
        assertEquals("'@cmd", UserDatabase.escapeCsvField("@cmd"))
        assertEquals("-5.39110", UserDatabase.escapeCsvField("-5.39110"))
    }

    @Test
    fun csvAndCustomTargetKeysAreLocaleInvariant() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val customRef = UserDatabase.targetRefFrom(null, 10.6847 to 41.2687, "Custom Spot")
            assertEquals("10.6847,41.2687", customRef.catalogEntry)

            val m31 = CatalogObject(
                id = 31,
                catalogLabel = "M",
                catalogEntry = "31",
                ra = 10.68471,
                dec = 41.26875,
                constellation = "Andromeda",
                objectType = "Galaxy",
                broadCategory = "Galaxy",
                magnitude = 3.4,
                surfaceBrightness = null,
                angularSize = null,
                commonName = "Andromeda",
                description = null,
                copyright = null
            )
            val listCsv = UserDatabase.buildManualListCsv(listOf(ResolvedListEntry(m31)))
            assertTrue(listCsv.contains("10.68471,41.26875,3.40"))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun formatsObservationTimestampIn12hAnd24h() {
        val tz = TimeZone.UTC
        val pmMs = LocalDateTime(2026, 11, 20, 22, 30).toInstant(tz).toEpochMilliseconds()
        val midnightMs = LocalDateTime(2026, 11, 21, 0, 5).toInstant(tz).toEpochMilliseconds()
        assertEquals(
            "2026-11-20 22:30",
            UserDatabase.formatObservationTimestamp(pmMs, is24Hour = true, timeZone = tz)
        )
        assertEquals(
            "2026-11-20 10:30 PM",
            UserDatabase.formatObservationTimestamp(pmMs, is24Hour = false, timeZone = tz)
        )
        assertEquals(
            "2026-11-21 12:05 AM",
            UserDatabase.formatObservationTimestamp(midnightMs, is24Hour = false, timeZone = tz)
        )
    }

    @Test
    fun allManualListsCsvIncludesListNameSkipsEmptyListsAndIsLocaleInvariant() {
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val m42 = CatalogObject(
                id = 42,
                catalogLabel = "M",
                catalogEntry = "42",
                ra = 83.8221,
                dec = -5.3911,
                constellation = "Ori",
                objectType = "Nebula",
                broadCategory = "Nebula",
                magnitude = 4.0,
                surfaceBrightness = null,
                angularSize = "85' × 60'",
                commonName = "Orion Nebula",
                description = null,
                copyright = null
            )
            val customSpot = CatalogObject(
                id = -1,
                catalogLabel = UserDatabase.CUSTOM_CATALOG_LABEL,
                catalogEntry = "10.6847,41.2687",
                ra = 10.6847,
                dec = 41.2687,
                constellation = null,
                objectType = UserDatabase.CUSTOM_CATALOG_LABEL,
                broadCategory = UserDatabase.CUSTOM_CATALOG_LABEL,
                magnitude = null,
                surfaceBrightness = null,
                angularSize = null,
                commonName = "Dark Patch",
                description = null,
                copyright = null
            )

            val csv = UserDatabase.buildAllManualListsCsv(
                listOf(
                    "Winter, \"Favorites\"" to listOf(ResolvedListEntry(m42)),
                    "Empty List" to emptyList(),
                    "Custom Targets" to listOf(ResolvedListEntry(customSpot))
                )
            )
            val lines = csv.trimEnd().lines()
            assertEquals(3, lines.size)
            assertEquals(
                "List Name,Name,Designation,Type,RA (J2000 deg),Dec (J2000 deg),Magnitude,Angular Size,Constellation",
                lines[0]
            )
            assertEquals(
                "\"Winter, \"\"Favorites\"\"\",Orion Nebula,M42,Nebula,83.82210,-5.39110,4.00,85' × 60',Ori",
                lines[1]
            )
            assertEquals(
                "Custom Targets,Dark Patch,,Custom,10.68470,41.26870,,,",
                lines[2]
            )
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun csvImportAutoDetectsAllThreeFormatsAndRoundTripsCleanly() {
        val m42 = CatalogObject(
            id = 42,
            catalogLabel = "M",
            catalogEntry = "42",
            ra = 83.8221,
            dec = -5.3911,
            constellation = "Ori",
            objectType = "Nebula",
            broadCategory = "Nebula",
            magnitude = 4.0,
            surfaceBrightness = null,
            angularSize = "85' × 60'",
            commonName = "Orion Nebula",
            description = null,
            copyright = null
        )

        // 1. Single observing list round-trip (with UTF-8 BOM & CRLF)
        val singleCsv = "\uFEFF" + UserDatabase.buildManualListCsv(listOf(ResolvedListEntry(m42)))
            .replace("\n", "\r\n")
        val parsedSingle = ObservingListCsv.parse(singleCsv)!!
        assertEquals(CsvImportFormat.SINGLE_LIST, parsedSingle.format)
        assertEquals(1, parsedSingle.rows.size)
        assertEquals("Orion Nebula", parsedSingle.rows[0].name)
        assertEquals("M42", parsedSingle.rows[0].designation)
        assertEquals(83.8221, parsedSingle.rows[0].raDeg!!, 1e-4)
        assertEquals(-5.3911, parsedSingle.rows[0].decDeg!!, 1e-4)

        // 2. Full observing lists export round-trip (preserves list order, quotes, formula-escaped names)
        val fullCsv = UserDatabase.buildAllManualListsCsv(
            listOf(
                "Winter, \"Favorites\"" to listOf(ResolvedListEntry(m42)),
                "=Special List" to listOf(ResolvedListEntry(m42))
            )
        )
        val parsedFull = ObservingListCsv.parse(fullCsv)!!
        assertEquals(CsvImportFormat.FULL_LISTS, parsedFull.format)
        assertEquals(2, parsedFull.rows.size)
        assertEquals("Winter, \"Favorites\"", parsedFull.rows[0].listName)
        assertEquals("=Special List", parsedFull.rows[1].listName)

        // 3. Observation log round-trip (multi-line notes, formula-neutralized notes, negative coords, sub-second ms)
        val obsBaseTimeMs = LocalDateTime(2026, 11, 20, 22, 30).toInstant(TimeZone.UTC)
            .toEpochMilliseconds()
        val obs = ObservationRecord(
            id = 1L,
            catalogLabel = "M",
            catalogEntry = "42",
            targetName = "Orion Nebula",
            objectType = "Nebula",
            raDeg = 83.8221,
            decDeg = -5.3911,
            observedAtMs = obsBaseTimeMs + 456L,
            observingNight = "2026-11-20",
            latDeg = 37.24,
            lonDeg = -121.88,
            altDeg = 45.2,
            azDeg = 140.5,
            notes = "- faint core, \"crisp\"\nO-III helped"
        )
        val obsCsv = UserDatabase.buildObservationsCsv(listOf(obs))
        val parsedObs = ObservingListCsv.parse(obsCsv)!!
        assertEquals(CsvImportFormat.OBSERVATIONS, parsedObs.format)
        assertEquals(1, parsedObs.rows.size)
        assertEquals(obsBaseTimeMs, parsedObs.rows[0].observedAtMs)
        assertEquals(obs.observedAtMs / 1000L, parsedObs.rows[0].observedAtMs!! / 1000L)
        assertEquals("2026-11-20", parsedObs.rows[0].observingNight)
        assertEquals("- faint core, \"crisp\"\nO-III helped", parsedObs.rows[0].notes)
        assertEquals(-121.88, parsedObs.rows[0].lonDeg!!, 1e-4)

        // 4. Header-only CSV returns empty rows (not unrecognized format); invalid/empty returns null
        val headerOnly = ObservingListCsv.parse(
            "Name,Designation,Type,RA (J2000 deg),Dec (J2000 deg)\n"
        )!!
        assertEquals(CsvImportFormat.SINGLE_LIST, headerOnly.format)
        assertTrue(headerOnly.rows.isEmpty())
        assertEquals(null, ObservingListCsv.parse(""))
        assertEquals(null, ObservingListCsv.parse("Foo,Bar\n1,2\n"))
    }

    @Test
    fun parseCatalogDesignationHandlesCompactSpacedAndUnprefixedForms() {
        assertEquals(CatalogDatabase.parseCatalogDesignation("M31"), "M" to "31")
        assertEquals(CatalogDatabase.parseCatalogDesignation("M031"), "M" to "31")
        assertEquals(CatalogDatabase.parseCatalogDesignation("NGC 224"), "NGC" to "224")
        assertEquals(CatalogDatabase.parseCatalogDesignation("NGC205A"), "NGC" to "205A")
        assertEquals(CatalogDatabase.parseCatalogDesignation("Col399"), "Col" to "399")
        assertEquals(CatalogDatabase.parseCatalogDesignation("Sh2 155"), "Sh2" to "155")
        assertEquals(CatalogDatabase.parseCatalogDesignation("Sh2-155"), "Sh2" to "155")
        assertEquals(CatalogDatabase.parseCatalogDesignation("B 33"), "B" to "33")
        assertEquals(CatalogDatabase.parseCatalogDesignation("RDS STF 738"), "RDS" to "STF 738")
        assertEquals(
            CatalogDatabase.parseCatalogDesignation("Solar System Moon"),
            "Solar System" to "Moon"
        )
        assertEquals(
            CatalogDatabase.parseCatalogDesignation("Asteroid 1 Ceres"),
            "Asteroid" to "1 Ceres"
        )
        assertEquals(
            CatalogDatabase.parseCatalogDesignation("Comet 1P/Halley"),
            "Comet" to "1P/Halley"
        )
        assertEquals(null, CatalogDatabase.parseCatalogDesignation("Jupiter"))
        assertEquals(null, CatalogDatabase.parseCatalogDesignation("Sirius"))
        assertEquals(null, CatalogDatabase.parseCatalogDesignation(""))
    }

    private fun testObj(
        id: Int,
        label: String = "M",
        entry: String = "1",
        type: String = "Galaxy",
        commonName: String? = null,
        mag: Double? = 5.0
    ) = CatalogObject(
        id = id, catalogLabel = label, catalogEntry = entry,
        ra = id * 10.0, dec = 10.0, constellation = null,
        objectType = type, broadCategory = type.lowercase(),
        magnitude = mag, surfaceBrightness = null, angularSize = null,
        commonName = commonName, description = null, copyright = null
    )

    @Test
    fun observingListPlaybackSkipsIneligibleAndStopsAtBoundaries() {
        val items = listOf(
            testObj(1, entry = "1"),
            testObj(2, entry = "2"),
            testObj(3, entry = "3"),
            testObj(4, entry = "4")
        )
        val above = setOf("2", "4")
        val eligible: (CatalogObject) -> Boolean = { it.catalogEntry in above }

        // Initial selection skips below-horizon item 0 and lands on item 1; all-ineligible returns null
        assertEquals(1, findNextPlayableIndex(items, -1, 1, eligible))
        assertEquals(null, findNextPlayableIndex(items, -1, 1) { false })

        // Forward and backward stepping skip ineligible entries and stop without wrapping at edges
        assertEquals(3, findNextPlayableIndex(items, 1, 1, eligible))
        assertEquals(null, findNextPlayableIndex(items, 3, 1, eligible))
        assertEquals(1, findNextPlayableIndex(items, 3, -1, eligible))
        assertEquals(null, findNextPlayableIndex(items, 1, -1, eligible))

        // Stepping from an entry that has since set below the horizon still advances cleanly
        assertEquals(3, findNextPlayableIndex(items, 2, 1, eligible))
        assertEquals(1, findNextPlayableIndex(items, 2, -1, eligible))
    }

    @Test
    fun skylistImportParsesNormalizesAndDerivesListNames() {
        val raw = "\uFEFFSkySafariObservingListVersion=3.0\r\n" +
                "SortedBy=Default Order\r\n" +
                "SkyObject=BeginObject\r\n\tObjectID=4,-1,-1\r\n\tCatalogNumber=LBN 974\r\n\tCatalogNumber=M 42\r\n\tCommonName=Orion Nebula\r\n\tDefaultIndex=1\r\nEndObject=SkyObject\r\n" +
                "SkyObject=BeginObject\r\n\tObjectID=4,-1,-1\r\n\tCatalogNumber=ACO 85\r\n\tCatalogNumber=Abell 85\r\n\tCommonName=Abell 85 Galaxy Cluster\r\n\tDefaultIndex=0\r\nSkyObject=EndObject\r\n"

        val parsed = ObservingListCsv.parse(raw)!!
        assertEquals(CsvImportFormat.SINGLE_LIST, parsed.format)
        assertEquals(2, parsed.rows.size)
        assertEquals("ACO 85 (Abell 85 Galaxy Cluster)", parsed.rows[0].displayLabel)
        assertFalse("Abell 85" in parsed.rows[0].candidateDesignations)
        assertEquals("LBN 974 (Orion Nebula)", parsed.rows[1].displayLabel)
        assertEquals(
            listOf("LBN 974", "M 42", "Orion Nebula"),
            parsed.rows[1].candidateDesignations
        )
        assertEquals(4, parsed.rows[1].objectIdType)

        assertEquals(SkySafariSkylist.extractStaticLookupKeys("Sh 2-155"), listOf("Sh2" to "155"))
        assertEquals(SkySafariSkylist.extractStaticLookupKeys("Cr 399"), listOf("Col" to "399"))
        assertEquals(SkySafariSkylist.extractStaticLookupKeys("Abell 39"), listOf("Abl" to "39"))
        assertTrue(SkySafariSkylist.extractStaticLookupKeys("ACO 85").isEmpty())
        assertTrue(SkySafariSkylist.extractStaticLookupKeys("Lynga 5").isEmpty())
        assertTrue(SkySafariSkylist.extractStaticLookupKeys("Lyngå 7").isEmpty())
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("α Ori"),
            listOf("Str" to "Alpha Orionis")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("Α Ori"),
            listOf("Str" to "Alpha Orionis")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("\u00B5 Cep"),
            listOf("Str" to "Mu Cephei")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("Alp Ori"),
            listOf("Str" to "Alpha Orionis")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("π³ Ori"),
            listOf("Str" to "Pi 3 Orionis")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("Alp Boo"),
            listOf("Str" to "Alpha Boötis")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("58 Ori"),
            listOf("Str" to "58 Orionis")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("80 Ursae Majoris"),
            listOf("Str" to "80 Ursae Majoris")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("HR 2061"),
            listOf("Str" to "HR 2061")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("3 Alp Lyr"),
            listOf("Str" to "Alpha Lyrae", "Str" to "3 Lyrae")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("Alp Gem A"),
            listOf("Str" to "Alpha Geminorum")
        )
        assertEquals(
            SkySafariSkylist.extractStaticLookupKeys("Alp Cen AB"),
            listOf("Str" to "Alpha Centauri")
        )

        val magSorted = ObservingListCsv.parse(
            "SkySafariObservingListVersion=3.0\nSortedBy=Magnitude\n" +
                    "SkyObject=BeginObject\nCatalogNumber=M 31\nDefaultIndex=5\nEndObject=SkyObject\n" +
                    "SkyObject=BeginObject\nCatalogNumber=M 42\nDefaultIndex=1\nEndObject=SkyObject\n"
        )!!
        assertEquals(listOf("M 31", "M 42"), magSorted.rows.map { it.designation })
        assertTrue(ObservingListCsv.parse("SkySafariObservingListVersion=3.0\n")!!.rows.isEmpty())

        assertEquals(
            "Spring Galaxies",
            ObservingListCsv.deriveImportedListName("Spring_Galaxies.skylist", "Fallback")
        )
        assertEquals("Fallback", ObservingListCsv.deriveImportedListName(".skylist", "Fallback"))
        assertEquals(
            "µ Boötis’",
            decodeUtf8OrWindows1252(
                byteArrayOf(
                    0xB5.toByte(),
                    ' '.code.toByte(),
                    'B'.code.toByte(),
                    'o'.code.toByte(),
                    0xF6.toByte(),
                    't'.code.toByte(),
                    'i'.code.toByte(),
                    's'.code.toByte(),
                    0x92.toByte()
                )
            )
        )
    }

    @Test
    fun skylistExportFormatsAllTypesEnrichesSiblingsAndReportsSkippedItems() {
        val ngc224 = testObj(2, "NGC", "224", "Galaxy", "Andromeda Galaxy")
        val entries = listOf(
            testObj(1, "H", "1", "Galaxy"),
            testObj(3, "Sh2", "155", "Nebula", "Cave Nebula"),
            testObj(4, "Str", "Kappa 1 Sculptoris", "Star"),
            testObj(-1, "Planet", "Jupiter", "Planet", "Jupiter"),
            testObj(-2, "Asteroid", "00001", "Asteroid", "Ceres"),
            testObj(-3, "Comet", "CK23A030", "Comet", "C/2023 A3 (Tsuchinshan-ATLAS)"),
            testObj(5, "Lyn", "1", "Open Cluster", "Berkeley 58"),
            testObj(10, "Lyn", "226", "Open Cluster", "vdB 1"),
            testObj(11, "Har", "51", "Globular Cluster", "ESO452-SC11"),
            testObj(7, "RDS", "108", "Multiple Star", "Polaris / Alpha UMi / 1 UMi"),
            testObj(8, "RDS", "52", "Multiple Star", "Sigma CrB / TZ Crb"),
            testObj(9, "SaM", "1438", "Multiple Star", "Theta1/2 Ori"),
            testObj(-5, "LBN", "999", "Nebula", "Synthetic LBN"),
            testObj(6, "SaM", "2", "Multiple Star", null),
            testObj(
                -4,
                UserDatabase.CUSTOM_CATALOG_LABEL,
                "10.0,20.0",
                UserDatabase.CUSTOM_CATALOG_LABEL,
                "Dark Spot"
            )
        ).map { ResolvedListEntry(it) }

        val exported = SkySafariSkylist.buildSkylist(entries) { o ->
            if (o.catalogLabel == "H") listOf(ngc224) else emptyList()
        }

        assertEquals(12, exported.exportedCount)
        assertEquals(listOf("Synthetic LBN (LBN 999)", "SaM 2", "Dark Spot"), exported.skippedNames)
        assertTrue(exported.content.contains("\tCatalogNumber=NGC 224\n"))
        assertFalse(exported.content.contains("CatalogNumber=H 1"))
        assertTrue(exported.content.contains("\tCatalogNumber=Sh 2-155\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=Kap1 Scl\n\tCatalogNumber=Kap 1 Scl\n"))
        assertTrue(exported.content.contains("\tObjectID=1,-1,-1\n\tCommonName=Jupiter\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=1 Ceres\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=C/2023 A3 (Tsuchinshan-ATLAS)\n\tCatalogNumber=C/2023 A3\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=Berkeley 58\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=vdB 1\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=ESO452-SC11\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=Alp UMi\n\tCatalogNumber=1 UMi\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=Sig CrB\n\tCatalogNumber=TZ CrB\n"))
        assertTrue(exported.content.contains("\tCatalogNumber=The1 Ori\n"))
        assertFalse(exported.content.contains("CatalogNumber=2 Ori"))
        assertFalse(exported.content.contains("CommonName=999"))
        assertEquals(12, ObservingListCsv.parse(exported.content)!!.rows.size)
    }

    @Test
    fun importResolutionGatesObjectIdLazilyMatchesCommonNamesAndProtectsCustomCoords() {
        val lyn653 = testObj(653, "Lyn", "653", "Open Cluster", "Lynga 5")
        val lyn591 = testObj(591, "Lyn", "591", "Open Cluster", "Melotte 111")
        val sar18 = testObj(18, "SaR", "18", "Star", "V 1469 Aql")
        val m42 = testObj(42, "M", "42", "Nebula", "Orion Nebula")
        val thetaBright = testObj(101, "Str", "Theta 1 Orionis", "Multiple Star", mag = 5.1)
        val thetaFaint = testObj(102, "Str", "Theta 1 Orionis", "Multiple Star", mag = 7.9)
        val ceres = testObj(-1, "Asteroid", "00001", "Asteroid", "Ceres")
        val irisAst = testObj(-2, "Asteroid", "00007", "Asteroid", "Iris")
        val activeAtlas = testObj(-3, "Comet", "CK24G030", "Comet", "C/2024 G3 (ATLAS)")
        val periodicAtlas = testObj(-4, "Comet", "0474P", "Comet", "474P/ATLAS")
        val sw1 = testObj(-5, "Comet", "0029P", "Comet", "29P/Schwassmann-Wachmann")
        var namedQueries = 0

        val fakeCatalogDb = object : CatalogDatabase {
            override fun getCatalogDescriptions() = emptyMap<String, String>()
            override fun getObjectsByDesignations(keys: Collection<Pair<String, String>>) =
                listOf(
                    m42,
                    thetaBright,
                    thetaFaint
                ).filter { (it.catalogLabel to it.catalogEntry) in keys }

            override fun getNamedObjects(): List<CatalogObject> {
                namedQueries++
                return listOf(m42, lyn653, lyn591, sar18)
            }

            override fun searchObjects(
                searchQuery: String, catalogFilter: String?, sortBy: String, magLimit: Double?,
                includeNullMagnitude: Boolean, typeFilters: Set<String>?, starFilter: Boolean?,
                visibilityFilter: String, lat: Double?, lon: Double?, targetRa: Double?,
                targetDec: Double?, maxDistanceDegrees: Double?, limit: Int, offset: Int,
                currentTimeMs: Long, extraTerms: List<String>
            ) = emptyList<CatalogObject>()
        }

        // Dynamic-only CSV rows (even expired comets) never trigger getNamedObjects()
        val csvExpiredComet = listOf(
            ParsedCsvRow(
                name = "C/1995 O1",
                designation = "Comet CJ95O010",
                objectType = "Comet",
                raDeg = 100.0,
                decDeg = 25.0
            )
        )
        val csvResolved = MainViewModel.resolveImportedRows(csvExpiredComet, fakeCatalogDb) {
            listOf(
                activeAtlas,
                periodicAtlas
            )
        }
        assertEquals(0, namedQueries)
        assertEquals("Comet|CJ95O010", csvResolved[0].second?.objectKey)

        val rows = listOf(
            ParsedCsvRow(
                name = "Iris",
                designation = "LBN 487",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("LBN 487", "Iris"),
                objectIdType = 4,
                displayLabel = "LBN 487 (Iris)"
            ),
            ParsedCsvRow(
                name = "",
                designation = "Lynga 5",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("Lynga 5"),
                objectIdType = 4,
                displayLabel = "Lynga 5"
            ),
            ParsedCsvRow(
                name = "",
                designation = "Mel 111",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("Mel 111"),
                objectIdType = 4,
                displayLabel = "Mel 111"
            ),
            ParsedCsvRow(
                name = "",
                designation = "V1469 Aql",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("V1469 Aql"),
                objectIdType = 2,
                displayLabel = "V1469 Aql"
            ),
            ParsedCsvRow(
                name = "Ceres",
                designation = "1 Ceres",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("1 Ceres", "Ceres"),
                objectIdType = 1,
                displayLabel = "1 Ceres"
            ),
            ParsedCsvRow(
                name = "ATLAS",
                designation = "C/2019 Y4 (ATLAS)",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("C/2019 Y4 (ATLAS)", "ATLAS"),
                objectIdType = 1,
                displayLabel = "C/2019 Y4 (ATLAS)"
            ),
            ParsedCsvRow(
                name = "",
                designation = "29P/Schwassmann-Wachmann 1",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("29P/Schwassmann-Wachmann 1"),
                objectIdType = 1,
                displayLabel = "29P"
            ),
            ParsedCsvRow(
                name = "",
                designation = "The1 Ori",
                objectType = "",
                raDeg = null,
                decDeg = null,
                candidateDesignations = listOf("The1 Ori"),
                objectIdType = 2,
                displayLabel = "The1 Ori"
            ),
            ParsedCsvRow(
                name = "Orion Nebula",
                designation = "",
                objectType = UserDatabase.CUSTOM_CATALOG_LABEL,
                raDeg = 12.34,
                decDeg = 56.78
            )
        )

        val resolved = MainViewModel.resolveImportedRows(rows, fakeCatalogDb) {
            listOf(ceres, irisAst, activeAtlas, periodicAtlas, sw1)
        }
        assertEquals(1, namedQueries)
        assertEquals(null, resolved[0].second)
        assertEquals("Lyn|653", resolved[1].second?.objectKey)
        assertEquals("Lyn|591", resolved[2].second?.objectKey)
        assertEquals("SaR|18", resolved[3].second?.objectKey)
        assertEquals("Asteroid|00001", resolved[4].second?.objectKey)
        assertEquals(null, resolved[5].second)
        assertEquals("Comet|0029P", resolved[6].second?.objectKey)
        assertEquals(thetaBright.ra, resolved[7].second?.raDeg)
        assertEquals(UserDatabase.CUSTOM_CATALOG_LABEL, resolved[8].second?.catalogLabel)
        assertEquals(12.34, resolved[8].second?.raDeg!!, 1e-4)
        assertEquals(
            "Messier (3)",
            MainViewModel.uniqueManualListName("Messier", setOf("messier", "messier (2)"))
        )
    }
}
