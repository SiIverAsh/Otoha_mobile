package io.github.otoha.core

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class WorkLanguageEditionsTest {
    @Test
    fun asmrOnePiercesDlsiteParentShellsAndProducesSymmetricEditions() {
        val declared = """[
            {"lang":"JPN","label":"日本語","workno":"RJ01671143","edition_id":53678,"edition_type":"language","display_order":1},
            {"lang":"CHI_HANS","label":"簡体中文","workno":"RJ01683350","edition_id":53678,"edition_type":"language","display_order":5},
            {"lang":"CHI_HANT","label":"繁体中文","workno":"RJ01683352","edition_id":53678,"edition_type":"language","display_order":7}
        ]"""
        val originalJson = """{
            "id":1671143,"source_id":"RJ01671143","title":"封印されし最強キョンシー",
            "original_workno":null,"language_editions":$declared,
            "other_language_editions_in_db":[
                {"id":1683351,"lang":"简体中文","title":"【简体中文版】被封印的最强僵尸","source_id":"RJ01683351","is_original":false},
                {"id":1683353,"lang":"繁體中文","title":"【繁体中文版】封印されし最強キョンシー","source_id":"RJ01683353","is_original":false}
            ],
            "translation_info":{"lang":null,"is_original":true,"is_parent":false,"is_child":false,"original_workno":null,"parent_workno":null}
        }"""
        val childJson = """{
            "id":1683351,"source_id":"RJ01683351","title":"【简体中文版】被封印的最强僵尸",
            "original_workno":"RJ01671143","language_editions":$declared,
            "other_language_editions_in_db":[
                {"id":1671143,"lang":"日本語","title":"封印されし最強キョンシー","source_id":"RJ01671143","is_original":true},
                {"id":1683353,"lang":"繁體中文","title":"【繁体中文版】封印されし最強キョンシー","source_id":"RJ01683353","is_original":false}
            ],
            "translation_info":{"lang":"CHI_HANS","is_original":false,"is_parent":false,"is_child":true,"original_workno":"RJ01671143","parent_workno":"RJ01683350"}
        }"""

        val original = AsmrOneParser.work(originalJson)
        val translated = AsmrOneParser.work(childJson)

        assertEquals("RJ01671143", original.originalWorkNumber)
        assertEquals("RJ01671143", translated.originalWorkNumber)
        assertEquals("RJ01671143", translated.canonicalWorkNumber)
        assertEquals(listOf("日本語", "简体中文", "繁體中文"), original.languageEditions.map { it.label })
        assertEquals(original.languageEditions, translated.languageEditions)
        assertEquals(listOf("1671143", "1683351", "1683353"), original.languageEditions.map { it.ref.id })
        assertEquals(listOf(true, false, false), original.languageEditions.map { it.isOriginal })
    }

    @Test
    fun officialMultiEditionWorksUsePrimaryDeclaredWorkNoAndCustomLabels() {
        val declared = """[
            {"lang":"CHI_HANS,CHI_HANT,JPN","label":"日本語音声　多言語字幕付き","workno":"RJ305407","edition_type":"language","display_order":1},
            {"lang":"CHI_HANS","label":"中文配音版 附简中字幕","workno":"RJ403014","edition_type":"language","display_order":2},
            {"lang":"CHI_HANT","label":"中文配音版 附繁中字幕","workno":"RJ403030","edition_type":"language","display_order":3}
        ]"""
        val dubWork = AsmrOneParser.work("""{
            "id":403014,"source_id":"RJ403014","title":"甘音酱 中文配音版",
            "original_workno":null,"language_editions":$declared,
            "other_language_editions_in_db":[
                {"id":305407,"lang":"日本語","title":"甘音酱","source_id":"RJ305407","is_original":true},
                {"id":403030,"lang":"繁體中文","title":"甘音醬 繁中版","source_id":"RJ403030","is_original":true}
            ],
            "translation_info":{"lang":null,"is_original":true,"original_workno":null}
        }""")

        assertEquals("RJ305407", dubWork.originalWorkNumber)
        assertEquals(
            listOf("日本語音声 多言語字幕付き", "中文配音版 附简中字幕", "中文配音版 附繁中字幕"),
            dubWork.languageEditions.map { it.label },
        )
        assertEquals(listOf(true, false, false), dubWork.languageEditions.map { it.isOriginal })
    }

    @Test
    fun multipleTranslatorsDisambiguateLabelsAndUnindexedOriginalsAreNotFabricated() {
        val work = AsmrOneParser.work("""{
            "id":1593332,"source_id":"RJ01593332","title":"訳版 A",
            "original_workno":"RJ01584763",
            "language_editions":[
                {"lang":"JPN","label":"日本語","workno":"RJ01584763","edition_type":"language","display_order":1},
                {"lang":"CHI_HANT","label":"繁体中文","workno":"RJ01593331","edition_type":"language","display_order":7}
            ],
            "other_language_editions_in_db":[
                {"id":1593424,"lang":"繁體中文","title":"訳版 B","source_id":"RJ01593424","is_original":false}
            ],
            "translation_info":{"lang":"CHI_HANT","is_original":false,"is_child":true,"original_workno":"RJ01584763","parent_workno":"RJ01593331"}
        }""")

        assertEquals("RJ01584763", work.originalWorkNumber)
        assertEquals(listOf("1593332", "1593424"), work.languageEditions.map { it.ref.id })
        assertEquals(
            listOf("繁體中文 · RJ01593332", "繁體中文 · RJ01593424"),
            work.languageEditions.map { it.label },
        )
        assertTrue(work.languageEditions.none { it.workNumber == "RJ01584763" })
    }

    @Test
    fun asmr18ResolvesDlsiteParentShellsAndKeepsOnlyHostedSiblingPages() = runBlocking {
        val requests = ConcurrentLinkedQueue<String>()
        val declared = """[
            {"workno":"RJ01671143","edition_type":"language","display_order":1,"label":"日本語","lang":"JPN"},
            {"workno":"RJ01683350","edition_type":"language","display_order":5,"label":"簡体中文","lang":"CHI_HANS"},
            {"workno":"RJ01683352","edition_type":"language","display_order":7,"label":"繁体中文","lang":"CHI_HANT"}
        ]"""
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            requests += url
            val (code, body) = when (url) {
                "https://www.dlsite.com/maniax/api/=/product.json?workno=RJ01683351&locale=ja_JP" -> 200 to """[{
                    "workno":"RJ01683351","work_name":"简中子版",
                    "translation_info":{"is_original":false,"is_parent":false,"is_child":true,"original_workno":"RJ01671143","parent_workno":"RJ01683350","child_worknos":[],"lang":"CHI_HANS"},
                    "language_editions":$declared
                }]"""
                "https://www.dlsite.com/maniax/api/=/product.json?workno=RJ01683350&locale=ja_JP" -> 200 to """[{
                    "workno":"RJ01683350","work_name":"简中父壳",
                    "translation_info":{"is_original":false,"is_parent":true,"is_child":false,"original_workno":"RJ01671143","child_worknos":["RJ01683351"],"lang":"CHI_HANS"},
                    "language_editions":$declared
                }]"""
                "https://www.dlsite.com/maniax/api/=/product.json?workno=RJ01683352&locale=ja_JP" -> 200 to """[{
                    "workno":"RJ01683352","work_name":"繁中父壳",
                    "translation_info":{"is_original":false,"is_parent":true,"is_child":false,"original_workno":"RJ01671143","child_worknos":["RJ01683353"],"lang":"CHI_HANT"},
                    "language_editions":$declared
                }]"""
                "https://asmr18.fans/boys/rj01671143/" -> 200 to """
                    <h1>原版タイトル</h1>
                    <video data-hls="MzQxMTc2MTBKUg" data-file="OHUzbS4zNDExNzYxMEpS"></video>
                """.trimIndent()
                "https://asmr18.fans/boys/rj01683353/" -> 404 to "Not found"
                else -> error("Unexpected URL: $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("Test").body(body.toResponseBody()).build()
        }.build()

        val http = SourceHttp(transport)
        val client = Asmr18Client(http)
        val current = WorkSummary(
            ref = Asmr18Parser.ref("https://asmr18.fans/boys/rj01683351/"),
            title = "简中标题",
            workNumber = "RJ01683351",
            rating = ContentRating.R18,
        )

        val info = requireNotNull(client.lookupLanguageEditions(current))
        assertEquals("RJ01671143", info.originalWorkNumber)
        assertEquals(listOf("日本語", "简体中文"), info.languageEditions.map { it.label })
        assertEquals(
            listOf("boys/rj01671143", "boys/rj01683351"),
            info.languageEditions.map { it.ref.id },
        )
        assertFalse(requests.any { "workno=RJ01671143" in it })
        assertFalse(requests.any { "/api/play.php" in it })
        assertNull(http.getAsmr18LanguageEditions(current.copy(ref = WorkRef(SourceId.ASMR_ONE, "1683351"))))
    }

    @Test
    fun catalogMergeCollapsesSameSourceEditionsOntoOriginalWithoutCrossingSources() {
        val jpRef = WorkRef(SourceId.ASMR_ONE, "1671143")
        val chsRef = WorkRef(SourceId.ASMR_ONE, "1683351")
        val editions = listOf(
            LanguageEdition(jpRef, "JPN", "日本語", "RJ01671143", isOriginal = true),
            LanguageEdition(chsRef, "CHI_HANS", "简体中文", "RJ01683351", isOriginal = false),
        )
        val chsWork = WorkSummary(
            ref = chsRef, title = "简中版", workNumber = "RJ01683351",
            originalWorkNumber = "RJ01671143", languageEditions = editions,
        )
        val jpWork = WorkSummary(
            ref = jpRef, title = "日本語原版", workNumber = "RJ01671143",
            originalWorkNumber = "RJ01671143", languageEditions = editions,
        )
        val standalone = WorkSummary(WorkRef(SourceId.ASMR_ONE, "999999"), "独立作品", "RJ999999")
        val otherSource = WorkSummary(
            WorkRef(SourceId.ASMR18, "boys/rj01671143"), "ASMR18 版", "RJ01671143",
            originalWorkNumber = "RJ01671143",
        )

        val merged = WorkLanguageEditions.mergeCatalogWorks(listOf(chsWork, standalone, jpWork, otherSource))
        assertEquals(listOf(jpRef, standalone.ref, otherSource.ref), merged.map { it.ref })
        assertEquals("日本語原版", merged.first().title)
        assertEquals(2, merged.first().languageEditions.size)
    }
}
