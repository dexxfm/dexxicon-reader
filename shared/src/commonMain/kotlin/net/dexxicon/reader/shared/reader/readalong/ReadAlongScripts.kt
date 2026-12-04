package net.dexxicon.reader.shared.reader.readalong

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * issue #495 — the scripts both readers run in the page to find a sentence: the same text on
 * Android and iOS, so they find the same one. Each takes the narrated element ids of the page's
 * document, in reading order, and returns one of them, or null.
 */
object ReadAlongScripts {
    /** The first narrated element on screen — where "Read along" starts from this page. */
    fun firstVisible(ids: List<String>): String = """
        (function(ids) {
          var w = window.innerWidth, h = window.innerHeight;
          for (var i = 0; i < ids.length; i++) {
            var el = document.getElementById(ids[i]);
            if (!el) continue;
            var rects = el.getClientRects();
            for (var j = 0; j < rects.length; j++) {
              var r = rects[j];
              if (r.width > 0 && r.right > 0 && r.left < w && r.bottom > 0 && r.top < h) return ids[i];
            }
          }
          return null;
        })(${idsJson(ids)})
    """.trimIndent()

    /** Whether element [id] shows on screen, at least in part ("true"/"false"). */
    fun isVisible(id: String): String = """
        (function(id) {
          var el = document.getElementById(id);
          if (!el) return false;
          var w = window.innerWidth, h = window.innerHeight, rects = el.getClientRects();
          for (var j = 0; j < rects.length; j++) {
            var r = rects[j];
            if (r.width > 0 && r.right > 0 && r.left < w && r.bottom > 0 && r.top < h) return true;
          }
          return false;
        })(${Json.encodeToString(String.serializer(), id)})
    """.trimIndent()

    /**
     * The sentence the selection starts in, else the first narrated one after it — "Read from
     * here" in the selection menu.
     */
    fun atSelection(ids: List<String>): String = """
        (function(ids) {
          var sel = window.getSelection();
          if (!sel || sel.rangeCount === 0) return null;
          var start = sel.getRangeAt(0).startContainer;
          var wanted = {};
          for (var i = 0; i < ids.length; i++) wanted[ids[i]] = true;
          for (var n = start; n; n = n.parentNode) {
            if (n.id && wanted[n.id]) return n.id;
          }
          for (var k = 0; k < ids.length; k++) {
            var el = document.getElementById(ids[k]);
            if (el && (start.compareDocumentPosition(el) & Node.DOCUMENT_POSITION_FOLLOWING)) return ids[k];
          }
          return null;
        })(${idsJson(ids)})
    """.trimIndent()

    /**
     * A script's answer as a plain string: Android hands back the JSON of the value
     * (`"\"text3-s5\""`, `null`), iOS the value itself; either way, the id or null.
     */
    fun result(raw: String?): String? {
        val value = raw?.trim() ?: return null
        if (value.isEmpty() || value == "null" || value == "undefined") return null
        if (!value.startsWith("\"")) return value
        return runCatching { Json.parseToJsonElement(value).jsonPrimitive.contentOrNull }.getOrNull()
    }

    /** Whether an [isVisible] answer says yes. */
    fun isTrue(raw: String?): Boolean = raw?.trim()?.let { it == "true" || it == "1" } == true

    private fun idsJson(ids: List<String>): String =
        Json.encodeToString(ListSerializer(String.serializer()), ids)
}
