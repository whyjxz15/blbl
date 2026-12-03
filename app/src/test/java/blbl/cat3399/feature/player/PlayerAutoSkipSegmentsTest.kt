package blbl.cat3399.feature.player

import blbl.cat3399.core.api.SponsorBlockCategories
import blbl.cat3399.core.api.SponsorBlockApi
import blbl.cat3399.core.prefs.SponsorBlockActionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAutoSkipSegmentsTest {
    @Test
    fun skipNearEndNeverSeeksBackward() {
        assertNull(autoSkipForwardTargetMs(9_800, 10_200, 10_000))
        assertNull(autoSkipForwardTargetMs(9_500, 10_000, 10_000))
        assertEquals(9_500L, autoSkipForwardTargetMs(8_000, 10_200, 10_000))
        assertEquals(9_000L, autoSkipForwardTargetMs(8_000, 9_000, null))
    }

    @Test
    fun highlightsAreDistinctPlayablePointsInTimeOrder() {
        val poi = segment("poi", "poi_highlight", "poi")
        val points = listOf(poi.copy(startMs = 3_000), poi, poi, poi.copy(startMs = -1),
            poi.copy(startMs = 10_000), segment("sponsor", "sponsor").copy(startMs = 500))
        assertEquals(listOf(1_000L, 3_000L), highlightPositionsMs(points, 10_000))
        assertEquals(listOf(1_000L, 3_000L, 10_000L), highlightPositionsMs(points, null))
    }

    @Test
    fun onlyUseSegmentsFromCurrentPartOrLegacyResponsesWithoutCids() {
        val first = SponsorBlockApi.Segment(1, 100, 500, "sponsor", null, "skip")
        val second = first.copy(cid = 2)
        val legacy = first.copy(cid = null)
        assertEquals(emptyList<SponsorBlockApi.Segment>(), SponsorBlockApi.pickSegmentsForCid(listOf(first), 2))
        assertEquals(emptyList<SponsorBlockApi.Segment>(), SponsorBlockApi.pickSegmentsForCid(listOf(first, legacy), 2))
        assertEquals(listOf(second), SponsorBlockApi.pickSegmentsForCid(listOf(first, second, legacy), 2))
        assertEquals(listOf(legacy), SponsorBlockApi.pickSegmentsForCid(listOf(legacy), 2))
    }

    @Test
    fun applyAutoSkipActionModes_dropsDisabledAndTagsOthers() {
        val segments =
            listOf(
                segment(id = "sponsor", category = "sponsor"),
                segment(id = "intro", category = "intro"),
                segment(id = "legacy_filler", category = "padding"),
            )
        val actions =
            mapOf(
                SponsorBlockCategories.SPONSOR to SponsorBlockActionMode.ALWAYS_SKIP,
                SponsorBlockCategories.FILLER to SponsorBlockActionMode.VISUAL_ONLY,
            )

        val applied = applyAutoSkipActionModes(segments, actions, minSegmentMs = 0L)

        assertEquals(listOf("sponsor", "legacy_filler"), applied.map { it.id })
        assertEquals(SponsorBlockActionMode.ALWAYS_SKIP, applied[0].skipMode)
        assertEquals(SponsorBlockActionMode.VISUAL_ONLY, applied[1].skipMode)
    }

    @Test
    fun applyAutoSkipActionModes_shortSegmentsBecomeVisualOnly() {
        val segments = listOf(segment(id = "short", category = "sponsor"))
        val actions = mapOf(SponsorBlockCategories.SPONSOR to SponsorBlockActionMode.ALWAYS_SKIP)

        val applied = applyAutoSkipActionModes(segments, actions, minSegmentMs = 5_000L)

        assertEquals(SponsorBlockActionMode.VISUAL_ONLY, applied.single().skipMode)
    }

    @Test
    fun skipOnceIsOnlyACandidateBeforeHandled() {
        val seg = segment(id = "sb:uuid-1", category = "sponsor").copy(skipMode = SponsorBlockActionMode.SKIP_ONCE)

        assertTrue(seg.isAutoSkipCandidate(emptySet()))
        assertFalse(seg.isAutoSkipCandidate(setOf("sb:uuid-1")))
        assertTrue(segment(id = "always", category = "sponsor").copy(skipMode = SponsorBlockActionMode.ALWAYS_SKIP).isAutoSkipCandidate(setOf("sb:uuid-1")))
        assertFalse(seg.copy(skipMode = SponsorBlockActionMode.MANUAL).isAutoSkipCandidate(emptySet()))
    }

    @Test
    fun filterAutoSkipSegments_should_keep_poi_markers_even_when_not_selectable() {
        val poi = segment(id = "poi", category = "poi_highlight", actionType = "poi")

        val applied = applyAutoSkipActionModes(listOf(poi), emptyMap(), minSegmentMs = 0L)

        assertEquals(listOf(poi), applied)
    }

    @Test
    fun segmentMarksCarryPerCategoryColors() {
        val duration = 10_000L
        val marks =
            buildAutoSkipSegmentMarks(
                listOf(
                    segment(id = "sponsor", category = "sponsor"),
                    segment(id = "padding", category = "padding"),
                ),
                duration,
                colorOverrides = mapOf(SponsorBlockCategories.SPONSOR to 0xFFFF3333.toInt()),
            )

        assertEquals(0xFFFF3333.toInt(), marks[0].color)
        assertEquals(SponsorBlockCategories.defaultSegmentColor(SponsorBlockCategories.FILLER), marks[1].color)

        val poiMarks =
            buildAutoSkipSegmentMarks(
                listOf(segment(id = "poi", category = "poi_highlight", actionType = "poi")),
                duration,
            )
        assertNull(poiMarks[0].color)
    }

    @Test
    fun segmentColorFallsBackThroughOverridesAndDefaults() {
        assertEquals(0xFF00D400.toInt(), SponsorBlockCategories.segmentColor("sponsor", emptyMap()))
        assertEquals(0xFFFF3333.toInt(), SponsorBlockCategories.segmentColor("sponsor", mapOf("sponsor" to 0xFFFF3333.toInt())))
        assertEquals(0xFFCCFF27.toInt(), SponsorBlockCategories.segmentColor("padding", mapOf("sponsor" to 0xFFFF3333.toInt())))
        assertEquals(0xFFCCFF27.toInt(), SponsorBlockCategories.segmentColor("padding", emptyMap()))
    }

    private fun segment(
        id: String,
        category: String,
        actionType: String = "skip",
    ) =
        SkipSegment(
            id = id,
            startMs = 1_000L,
            endMs = 2_000L,
            category = category,
            source = "test",
            actionType = actionType,
        )
}
