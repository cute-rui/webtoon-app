package moe.rui.webtoon

import kotlinx.serialization.json.Json
import moe.rui.webtoon.core.Repo
import moe.rui.webtoon.core.RepoException
import moe.rui.webtoon.data.BoardDto
import moe.rui.webtoon.data.PreviewDto
import moe.rui.webtoon.data.SettingsDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * JVM 单测：只覆盖「Kotlin 侧必须和 Rust 对齐的契约」。
 * 真实网络/解析逻辑在 Rust 里，由 `cargo test` 覆盖（CI 的 rust job）。
 */
class DtoParseTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun boardPayloadMatchesRustOutput() {
        val raw = """
            {
              "tab": "ranking",
              "page": 2,
              "limit": 24,
              "total": 120,
              "totalPages": 5,
              "items": [
                {
                  "titleId": 857023,
                  "titleName": "인외 콤플렉스",
                  "author": "윤박",
                  "cover": "http://192.168.0.100:8787/api/img?u=https%3A%2F%2Fimage-comic.pstatic.net%2Fx.jpg",
                  "starScore": 9.87,
                  "genre": "드라마",
                  "finished": false,
                  "adult": false,
                  "new": true,
                  "episodes": 42,
                  "rank": 1
                }
              ]
            }
        """.trimIndent()

        val dto = json.decodeFromString<BoardDto>(raw)
        assertEquals(2, dto.page)
        assertEquals(5, dto.totalPages)
        assertEquals(1, dto.items.size)
        val card = dto.items.first()
        assertEquals(857023L, card.titleId)
        assertTrue(card.new)
        assertTrue(card.cover.startsWith("http://192.168.0.100:8787/api/img?u="))
        assertEquals(9.87, card.starScore, 0.0001)
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val raw = """{"titleId":1,"no":2,"access":"ok","accessText":"可读","images":["a"],"brandNewField":123}"""
        val dto = json.decodeFromString<PreviewDto>(raw)
        assertEquals("ok", dto.access)
        assertEquals(1, dto.images.size)
    }

    @Test
    fun settingsDefaultsAreSane() {
        val s = SettingsDto()
        assertEquals(24, s.pageLimit)
        assertTrue(s.proxyImages)
        assertEquals("system", s.theme)
    }

    @Test
    fun envelopeErrorBecomesException() {
        val raw = """{"ok":false,"error":"连不上后端"}"""
        try {
            Repo.parse<BoardDto>(raw)
            fail("应该抛 RepoException")
        } catch (e: RepoException) {
            assertEquals("连不上后端", e.message)
        }
    }

    @Test
    fun envelopeSuccessUnwrapsData() {
        val raw = """{"ok":true,"data":{"tab":"new","page":1,"limit":24,"total":0,"totalPages":1,"items":[]}}"""
        val dto = Repo.parse<BoardDto>(raw)
        assertEquals("new", dto.tab)
        assertTrue(dto.items.isEmpty())
    }
}
