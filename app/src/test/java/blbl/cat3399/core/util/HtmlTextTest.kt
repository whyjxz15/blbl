package blbl.cat3399.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class HtmlTextTest {
    @Test
    fun text_without_ampersand_is_returned_as_is() {
        val text = "普通评论 [doge]"
        assertSame(text, decodeHtmlEntities(text))
    }

    @Test
    fun named_entities_are_decoded() {
        assertEquals("a & b <c> \"d\" 'e' f", decodeHtmlEntities("a &amp; b &lt;c&gt; &quot;d&quot; &apos;e&apos;&nbsp;f"))
        assertEquals("…—·“”", decodeHtmlEntities("&hellip;&mdash;&middot;&ldquo;&rdquo;"))
    }

    @Test
    fun numeric_entities_are_decoded() {
        assertEquals("\"引号\"", decodeHtmlEntities("&#34;引号&#34;"))
        assertEquals("A😀", decodeHtmlEntities("&#x41;&#x1F600;"))
    }

    @Test
    fun unknown_or_invalid_entities_are_left_untouched() {
        assertEquals("&unknown; &#0; &#x110000; & alone", decodeHtmlEntities("&unknown; &#0; &#x110000; & alone"))
    }
}
