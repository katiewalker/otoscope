package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.singlePageApplication
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.sessions.SessionTransportTransformerMessageAuthentication
import io.ktor.server.sessions.Sessions
import io.ktor.server.sessions.clear
import io.ktor.server.sessions.cookie
import io.ktor.server.sessions.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import io.ktor.server.util.getOrFail
import io.ktor.utils.io.toByteArray
import java.security.SecureRandom
import java.time.Instant
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import otoscope.api.model.Error
import otoscope.api.model.GetChangeListResponse
import otoscope.api.model.GetViewerResponse
import otoscope.api.model.ListChangeListsResponse
import otoscope.types.ChangeListId
import otoscope.webhooks.WebhookHandler
import otoscope.webhooks.WebhookResult
import otoscope.webhooks.WebhookVerifier

/** Short-lived cookie holding the OAuth state between /auth/login and /auth/callback. */
@Serializable data class SignInState(val state: String, val returnTo: String)

fun main() {
    val config = Config.fromEnv()
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") { otoscope(config) }
        .start(wait = true)
}

/** The whole backend: sign-in, webhooks, the API and the web app's files. */
fun Application.otoscope(config: Config, http: HttpClient = defaultHttpClient()) {
    val log = LoggerFactory.getLogger("otoscope")
    val store = TokenStore(config.dataDir.resolve("tokens.enc"), config.tokenKey)
    val github = GitHubApi(http)
    val auth = GitHubAuth(config, store, http, github)
    val webhooks = WebhookHandler(WebhookVerifier(config.webhookSecret), auth)
    val random = SecureRandom()

    install(CallLogging) { filter { !it.request.path().startsWith("/assets/") } }
    install(ContentNegotiation) {
        json(
            Json {
                explicitNulls = false
                ignoreUnknownKeys = true
            },
        )
    }
    install(Sessions) {
        cookie<SignIn>("otoscope_session") {
            cookie.httpOnly = true
            cookie.secure = config.secureCookies
            cookie.extensions["SameSite"] = "Lax"
            cookie.path = "/"
            cookie.maxAgeInSeconds = 180.days.inWholeSeconds
            transform(SessionTransportTransformerMessageAuthentication(config.sessionKey))
        }
        cookie<SignInState>("otoscope_signin") {
            cookie.httpOnly = true
            cookie.secure = config.secureCookies
            cookie.extensions["SameSite"] = "Lax"
            cookie.path = "/auth"
            cookie.maxAgeInSeconds = 10.minutes.inWholeSeconds
            transform(SessionTransportTransformerMessageAuthentication(config.sessionKey))
        }
    }
    install(StatusPages) {
        exception<NotSignedIn> { call, e ->
            call.sessions.clear<SignIn>()
            call.respond(HttpStatusCode.Unauthorized, Error(e.message ?: "Not signed in"))
        }
        exception<NotFound> { call, e ->
            call.respond(HttpStatusCode.NotFound, Error(e.message ?: "Not found"))
        }
        // Ktor throws this for a missing or malformed parameter, e.g. from getOrFail.
        exception<BadRequestException> { call, e ->
            call.respond(HttpStatusCode.BadRequest, Error(e.message ?: "Bad request"))
        }
        exception<Throwable> { call, e ->
            log.error("Request failed: ${call.request.path()}", e)
            call.respond(HttpStatusCode.InternalServerError, Error("Something went wrong"))
        }
    }

    routing {
        get("/healthz") { call.respondText("ok") }

        route("/auth") {
            get("/login") {
                val state = ByteArray(24).also(random::nextBytes).toHex()
                val returnTo =
                    call.request.queryParameters["returnTo"]?.takeIf {
                        it.startsWith("/") && !it.startsWith("//")
                    } ?: "/"
                call.sessions.set(SignInState(state, returnTo))
                call.respondRedirect(auth.authorizeUrl(state))
            }
            get("/callback") {
                val expected = call.sessions.get<SignInState>()
                call.sessions.clear<SignInState>()
                val code = call.request.queryParameters["code"]
                val state = call.request.queryParameters["state"]
                if (expected == null || code == null || state != expected.state) {
                    call.respondText(
                        "Sign-in failed. Go back to otoscope and try again.",
                        status = HttpStatusCode.BadRequest,
                    )
                    return@get
                }
                call.sessions.set(auth.completeSignIn(code))
                call.respondRedirect(expected.returnTo)
            }
            post("/logout") {
                // Signs out this browser only. The tokens stay, so other browsers stay signed in.
                call.sessions.clear<SignIn>()
                call.respond(HttpStatusCode.NoContent)
            }
        }

        post("/webhook/github") {
            val body = call.receiveChannel().toByteArray()
            val result =
                webhooks.handle(
                    event = call.request.header("X-GitHub-Event"),
                    delivery = call.request.header("X-GitHub-Delivery"),
                    signature = call.request.header("X-Hub-Signature-256"),
                    body = body,
                )
            when (result) {
                WebhookResult.BAD_SIGNATURE ->
                    call.respond(HttpStatusCode.Unauthorized, Error("Bad signature"))
                WebhookResult.ACCEPTED,
                WebhookResult.DUPLICATE -> call.respond(HttpStatusCode.Accepted, "")
            }
        }

        route("/api") {
            read("GetViewer", auth) {
                GetViewerResponse(viewer = github.viewer(it.accessToken).user.toPerson())
            }
            read("ListChangeLists", auth) {
                val page =
                    github.listChangeLists(it, resumeToken = request.queryParameters["resumeToken"])
                ListChangeListsResponse(
                    changeLists =
                        page.changeLists
                            .filter { cl -> cl.isWaitingOnUser() }
                            .map { cl -> cl.toSummary() }
                            .sortedByDescending { cl -> Instant.parse(cl.lastActivity.at) },
                    resumeToken = page.resumeToken,
                    searchLimitReached = page.searchLimitReached,
                )
            }
            read("GetChangeList", auth) {
                val query = request.queryParameters
                val id =
                    ChangeListId(
                        query.getOrFail("owner"),
                        query.getOrFail("repo"),
                        query.getOrFail<Int>("changeListNumber"),
                    )
                val cl = github.getChangeList(it, id)
                GetChangeListResponse(
                    summary = cl.facts.toSummary(),
                    descriptionHtml = cl.descriptionHtml,
                )
            }
        }

        // Any other GET gets the web app, which routes in the browser.
        config.webDir?.let { dir ->
            singlePageApplication {
                filesPath = dir.toString()
                defaultPage = "index.html"
            }
        }
    }
}

/** Serves GET /api/<name>, answering with what [answer] returns as the signed-in user. */
private inline fun <reified T : Any> Route.read(
    name: String,
    auth: GitHubAuth,
    crossinline answer: suspend ApplicationCall.(UserTokens) -> T,
) =
    get("/$name") {
        call.respond(auth.asUser(call.sessions.get<SignIn>()) { call.answer(it) })
    }

fun defaultHttpClient() =
    HttpClient(CIO) {
        install(ClientContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
