package otoscope

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class AppTest {
    @Test fun `health check answers`() = testApplication {
        application { otoscope(Config(port = 0, webDir = null)) }
        assertEquals("ok", client.get("/healthz").bodyAsText())
    }

    @Test fun `serves the web app at any address so browser routing works`() {
        val web = Files.createTempDirectory("web")
        Files.writeString(web.resolve("index.html"), "<p>otoscope</p>")
        testApplication {
            application { otoscope(Config(port = 0, webDir = web)) }
            for (path in listOf("/", "/katiewalker/otoscope/1")) {
                val r = client.get(path)
                assertEquals(HttpStatusCode.OK, r.status, path)
                assertEquals("<p>otoscope</p>", r.bodyAsText(), path)
            }
        }
    }
}
