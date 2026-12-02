package blbl.cat3399.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerAutoNextPrefetchTest {
    @Test
    fun prefetch_needs_bvid_and_positive_cid() {
        assertNull(prefetchMediaOf(bvid = "", aid = 1L, cid = 2L, epId = null))
        assertNull(prefetchMediaOf(bvid = "   ", aid = 1L, cid = 2L, epId = null))
        assertNull(prefetchMediaOf(bvid = "BV1xx411c7mD", aid = 1L, cid = null, epId = null))
        assertNull(prefetchMediaOf(bvid = "BV1xx411c7mD", aid = 1L, cid = 0L, epId = null))
        assertNull(prefetchMediaOf(bvid = "BV1xx411c7mD", aid = 1L, cid = -5L, epId = null))
    }

    @Test
    fun prefetch_trims_bvid_and_drops_non_positive_ids() {
        assertEquals(
            PrefetchMedia(bvid = "BV1xx411c7mD", aid = null, cid = 42L, epId = null),
            prefetchMediaOf(bvid = " BV1xx411c7mD ", aid = 0L, cid = 42L, epId = -1L),
        )
        assertEquals(
            PrefetchMedia(bvid = "BV1xx411c7mD", aid = 7L, cid = 42L, epId = 9L),
            prefetchMediaOf(bvid = "BV1xx411c7mD", aid = 7L, cid = 42L, epId = 9L),
        )
    }
}
