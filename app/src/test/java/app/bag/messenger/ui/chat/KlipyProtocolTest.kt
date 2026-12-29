package app.bag.messenger.ui.chat

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KlipyProtocolTest {
    private val gif = "https://static1.klipy.com/ii/test/sample.gif?delivery=1&token=fake%2Bvalue"
    private val jpeg = "https://static.klipy.com/ii/test/sample.jpg?delivery=2"
    private val customer = "12345678-1234-4321-a123-123456789012"
    private val fixtureKey = "mock-key-123"

    private fun item(id:String, url:String=gif):JSONObject = JSONObject()
        .put("slug",id).put("type","gif").put("title","Fixture "+id).put("username","fixture creator")
        .put("file",JSONObject().put("md",JSONObject().put("gif",JSONObject().put("url",url)
            .put("size",123).put("width",120).put("height",120)))
            .put("sm",JSONObject().put("jpg",JSONObject().put("url",jpeg).put("size",20)
                .put("width",120).put("height",120))))
    private fun page(vararg items:JSONObject):JSONObject = JSONObject().put("result",true).put("data",
        JSONObject().put("current_page",1).put("has_next",true).put("data",JSONArray(items.toList())))

    @Test fun preservesExactProviderUrlsAndOrder() {
        val p=KlipyProtocol.parsePage(page(item("z"), item("a"), item("z")),1)
        assertEquals(listOf("z","a","z"),p.items.map{it.slug})
        assertEquals(gif,p.items.first().gifUrl)
        assertEquals(jpeg,p.items.first().previewUrl)
        assertEquals("fixture creator",p.items.first().credit)
        assertTrue(p.next)
        val ref=p.items.first().reference()!!
        val text=ref.message()
        assertTrue(text.contains(gif))
        assertEquals(ref,KlipyReference.parse(text))
        assertFalse(text.contains(fixtureKey))
        assertFalse(text.contains(customer))
    }

    @Test fun rejectsUntrustedUrlsWithoutRemovingSlots() {
        val urls=listOf(
            "http://static.klipy.com/x.gif",
            "https://static.klipy.com.evil.test/x.gif",
            "https://static.klipy.com@evil.test/x.gif",
            "https://evil.test/static.klipy.com/x.gif",
            "https://static.klipy.com:444/x.gif",
            "https://static.klipy.com/x.gif#fragment",
            "https://static.klipy.com/x.html",
            "https://api.klipy.com/x.gif",
            "file:///tmp/x.gif")
        urls.forEach { assertFalse(it,KlipyProtocol.mediaUrl(it,"gif")) }
        val p=KlipyProtocol.parsePage(page(item("one"),item("two",urls.first()),item("three")),1)
        assertEquals(listOf("one","two","three"),p.items.map{it.slug})
        assertNull(p.items[1].gifUrl)
        assertNull(KlipyReference.parse(p.items[0].reference()!!.message().replace(gif,urls.first())))
        assertThrows(IllegalArgumentException::class.java){
            KlipyProtocol.parsePage(page(item("one").put("type","ad"),item("two")),1)
        }
    }

    @Test fun searchAndTrendingUseOnlyAnonymousProviderData() {
        val u=KlipyProtocol.resultsUrl(fixtureKey,customer,"привет",1,"ru_RU")
        assertEquals("api.klipy.com",u.host)
        assertEquals("/api/v1/mock-key-123/gifs/search",u.encodedPath)
        assertEquals("привет",u.queryParameter("q"))
        assertEquals(customer,u.queryParameter("customer_id"))
        assertEquals("high",u.queryParameter("content_filter"))
        assertEquals("gif,jpg",u.queryParameter("format_filter"))
        assertEquals(setOf("q","page","per_page","customer_id","locale","content_filter","format_filter"),u.queryParameterNames)
        val trending=KlipyProtocol.resultsUrl(fixtureKey,customer,"",1,"ru_RU")
        assertTrue(trending.encodedPath.endsWith("/trending"));assertNull(trending.queryParameter("q"))
    }

    @Test fun mediaResponseBoundAndTypeEnforced() = runBlocking {
        val oversized = KlipyClient(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ByteArray(KlipyProtocol.MAX_THUMB+1).toResponseBody("image/jpeg".toMediaType())).build()
        }.build())
        assertTrue(runCatching { oversized.media(jpeg,false) }.isFailure)
        val unrelated = KlipyClient(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("<html>bad</html>".toResponseBody("text/html".toMediaType())).build()
        }.build())
        assertTrue(runCatching { unrelated.media(gif,true) }.isFailure)
    }

    @Test fun mockedApiAndMediaDoNotContactRealProvider() = runBlocking {
        val requests=mutableListOf<Request>()
        val bodies=mutableListOf<String>()
        val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).addInterceptor { chain ->
            val r=chain.request();requests+=r
            val outgoing=Buffer()
            r.body?.writeTo(outgoing);bodies+=outgoing.readUtf8()
            val content=when{
                r.url.host=="static1.klipy.com" -> "GIF89a"
                r.url.encodedPath.endsWith("/search") -> page(item("fixture")).toString()
                else -> """{"result":true}"""
            }
            val type=if(r.url.host=="static1.klipy.com")"image/gif" else "application/json"
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(content.toResponseBody(type.toMediaType())).build()
        }.build()
        val api=KlipyClient(http)
        val p=api.results(fixtureKey,customer,"hello",1,"ru_RU")
        assertEquals("fixture",p.items.single().slug)
        assertTrue(api.share(fixtureKey,customer,"fixture","hello"))
        assertTrue(api.report(fixtureKey,customer,"fixture","broken"))
        assertArrayEquals("GIF89a".toByteArray(),api.media(gif,true))
        assertEquals(gif,requests[3].url.toString())
        assertEquals("no-store",requests[3].header("Cache-Control"))
        assertNull(requests[3].header("Authorization"))
        assertNull(requests[3].header("Cookie"))
        assertFalse(requests[3].url.toString().contains(fixtureKey))
        assertEquals(setOf("customer_id","q"),JSONObject(bodies[1]).keys().asSequence().toSet())
        assertEquals(setOf("customer_id","reason"),JSONObject(bodies[2]).keys().asSequence().toSet())
        val before=requests.size
        assertTrue(runCatching{api.media("https://example.test/image.gif",true)}.isFailure)
        assertEquals(before,requests.size)
    }
}
