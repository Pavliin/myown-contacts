package app.myown.contacts

import app.myown.core.dav.CardDavClient
import app.myown.core.dav.DavClient
import app.myown.core.dav.NcAccount
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** Faux serveur CardDAV en mémoire : carnets, versions (ETag), refus 412, synchro par jeton, erreurs au choix. */
class FakeCardDav : Dispatcher() {
    val server = MockWebServer().also { it.dispatcher = this }
    /** Carnets : chemin et droit d'écriture. */
    val books = linkedMapOf("/dav/perso/" to true)
    val cards = linkedMapOf<String, Pair<Int, String>>()
    /** Envois et suppressions acceptés, dans l'ordre. */
    val writes = mutableListOf<String>()
    /** Code d'erreur renvoyé à toute écriture de ce chemin ("*" : à toute demande). */
    val errors = mutableMapOf<String, Int>()
    private val removed = mutableMapOf<String, Int>()
    private var version = 0

    fun store(path: String, vcard: String) { cards[path] = ++version to vcard; removed.remove(path) }
    fun remove(path: String) { cards.remove(path); removed[path] = ++version }
    fun url(path: String) = server.url(path).toString()
    fun client() = CardDavClient(DavClient(NcAccount(server.url("/").toString(), "robin", "x"), "test"))

    @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
        errors["*"]?.let { return MockResponse().setResponseCode(it) }
        val path = request.path!!
        val body = request.body.readUtf8()
        val current = cards[path]
        val stale = request.getHeader("If-Match")?.let { it != current?.let { c -> "\"${c.first}\"" } } == true ||
            (request.getHeader("If-None-Match") == "*" && current != null)
        return when (request.method) {
            "PROPFIND" -> when {
                "current-user-principal" in body -> multistatus(prop(path, "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
                "addressbook-home-set" in body -> multistatus(prop(path, "<c:addressbook-home-set><d:href>/dav/</d:href></c:addressbook-home-set>"))
                else -> multistatus(books.entries.joinToString("") { (b, writable) ->
                    prop(b, "<d:resourcetype><d:collection/><c:addressbook/></d:resourcetype><d:displayname>${b.trim('/').substringAfter('/')}</d:displayname>" +
                        "<d:current-user-privilege-set><d:privilege><d:read/></d:privilege>${if (writable) "<d:privilege><d:write/></d:privilege>" else ""}</d:current-user-privilege-set>")
                })
            }
            "MKCOL" -> { books[path] = true; MockResponse().setResponseCode(201) }
            "GET" -> if (current == null) MockResponse().setResponseCode(404) else MockResponse().setHeader("ETag", "\"${current.first}\"").setBody(current.second)
            "PUT", "DELETE" -> when {
                path in errors -> MockResponse().setResponseCode(errors.getValue(path))
                stale -> MockResponse().setResponseCode(412)
                request.method == "PUT" -> { store(path, body); writes += "PUT $path"; MockResponse().setResponseCode(201).setHeader("ETag", "\"$version\"") }
                else -> { remove(path); writes += "DELETE $path"; MockResponse().setResponseCode(204) }
            }
            "REPORT" -> if ("addressbook-multiget" in body) multistatus(Regex("<d:href>(.*?)</d:href>").findAll(body).joinToString("") { m ->
                val c = cards[m.groupValues[1]]
                if (c == null) gone(m.groupValues[1]) else prop(m.groupValues[1], "<d:getetag>\"${c.first}\"</d:getetag><c:address-data>${c.second.replace("&", "&amp;").replace("<", "&lt;")}</c:address-data>")
            }) else {
                val since = Regex("<d:sync-token>(\\d*)</d:sync-token>").find(body)?.groupValues?.get(1)?.toIntOrNull()
                val changed = cards.filter { it.key.startsWith(path) && it.value.first > (since ?: 0) }.keys
                multistatus(changed.joinToString("") { prop(it, "<d:getetag>\"${cards.getValue(it).first}\"</d:getetag>") } +
                    (if (since == null) "" else removed.filter { it.key.startsWith(path) && it.value > since }.keys.joinToString("", transform = ::gone)) +
                    "<d:sync-token>$version</d:sync-token>")
            }
            else -> MockResponse().setResponseCode(405)
        }
    }

    private fun prop(href: String, props: String) =
        "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    private fun gone(href: String) = "<d:response><d:href>$href</d:href><d:status>HTTP/1.1 404 Not Found</d:status></d:response>"
    private fun multistatus(content: String) = MockResponse().setResponseCode(207).setHeader("Content-Type", "application/xml")
        .setBody("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:carddav">$content</d:multistatus>""")
}
