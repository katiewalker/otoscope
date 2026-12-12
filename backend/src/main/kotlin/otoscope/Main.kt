package otoscope

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.singlePageApplication
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun main() {
    val config = Config.fromEnv()
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") { otoscope(config) }.start(wait = true)
}

/** The whole backend: health check and the web app's files. */
fun Application.otoscope(config: Config) {
    install(CallLogging) { filter { !it.request.path().startsWith("/assets/") } }

    routing {
        get("/healthz") { call.respondText("ok") }

        // Any other GET gets the web app, which routes in the browser.
        config.webDir?.let { dir ->
            singlePageApplication {
                filesPath = dir.toString()
                defaultPage = "index.html"
            }
        }
    }
}
