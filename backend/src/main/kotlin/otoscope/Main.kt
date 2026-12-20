package otoscope

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation as ClientContentNegotiation
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.auth.session
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.singlePageApplication
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.NotFoundException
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
import io.ktor.server.routing.RoutingContext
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
import io.ktor.server.sse.SSE
import io.ktor.server.sse.heartbeat
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import io.ktor.utils.io.toByteArray
import java.security.SecureRandom
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import otoscope.api.model.Error
import otoscope.repos.RepoCopies
import otoscope.webhooks.ChangeBus
import otoscope.webhooks.WebhookHandler
import otoscope.webhooks.WebhookResult
import otoscope.webhooks.WebhookVerifier

fun main() {
    val config = Config.fromEnv()
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") { otoscope(config) }
        .start(wait = true)
}

/** The whole backend: sign-in, webhooks, the API and the web app's files. */
fun Application.otoscope(
    config: Config,
    http: HttpClient = defaultHttpClient(),
    changes: ChangeBus = ChangeBus(),
    repoCopiesFor: (GitHubApi) -> RepoCopies = { RepoCopies(config.dataDir.resolve("repos"), it) },
) {
    val log = LoggerFactory.getLogger("otoscope")
    val store = TokenStore(config.dataDir.resolve("tokens.enc"), config.tokenKey)
    val github = GitHubApi(http)
    val auth = GitHubAuth(config, store, http, github)
    val api = OtoscopeApi(github, auth, changes, repoCopiesFor(github))
    val webhooks = WebhookHandler(WebhookVerifier(config.webhookSecret), auth, github, changes)

    install(CallLogging) { filter { !it.request.path().startsWith("/assets/") } }
    install(ContentNegotiation) {
        json(
            Json {
                explicitNulls = false
                ignoreUnknownKeys = true
            },
        )
    }
    install(SSE)
    installSessions(config)
    installSignedInCheck(auth)
    install(StatusPages) {
        exception<NotSignedIn> { call, exception ->
            call.sessions.clear<SignIn>()
            call.respond(HttpStatusCode.Unauthorized, Error(exception.message ?: "Not signed in"))
        }
        exception<NotFoundException> { call, exception ->
            call.respond(HttpStatusCode.NotFound, Error(exception.message ?: "Not found"))
        }
        // Ktor throws this for a missing or malformed parameter, e.g. from getOrFail.
        exception<BadRequestException> { call, exception ->
            call.respond(HttpStatusCode.BadRequest, Error(exception.message ?: "Bad request"))
        }
        exception<Throwable> { call, exception ->
            log.error("Request failed: ${call.request.path()}", exception)
            call.respond(HttpStatusCode.InternalServerError, Error("Something went wrong"))
        }
    }

    routing {
        get("/healthz") { call.respondText("ok") }

        get("/auth/login") { startSignIn(auth) }
        get("/auth/callback") { finishSignIn(auth) }
        post("/auth/logout") { signOut() }

        post("/webhook/github") { receiveWebhook(webhooks) }

        read("/api/GetViewer", auth) { api.getViewer(it) }
        read("/api/ListChangeLists", auth) { api.listChangeLists(it, request.queryParameters) }
        read("/api/GetChangeList", auth) { api.getChangeList(it, request.queryParameters) }
        read("/api/GetDiff", auth) { api.getDiff(it, request.queryParameters) }
        watch("/api/WatchChanges") { signIn, lastEventId ->
            api.watchChanges(signIn, lastEventId)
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

private const val SIGNED_IN = "signed-in"

/**
 * Protects the routes inside authenticate([SIGNED_IN]): they answer 401 unless the user is signed
 * in.
 */
private fun Application.installSignedInCheck(auth: GitHubAuth) {
    val log = LoggerFactory.getLogger("otoscope")
    install(Authentication) {
        session<SignIn>(SIGNED_IN) {
            validate { signIn ->
                try {
                    auth.asUser(signIn) { signIn }
                } catch (exception: NotSignedIn) {
                    log.info("Refused user {}: {}", signIn.userId, exception.message)
                    null
                }
            }
            challenge {
                call.sessions.clear<SignIn>()
                call.respond(HttpStatusCode.Unauthorized, Error("Not signed in"))
            }
        }
    }
}

private fun Application.installSessions(config: Config) {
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
}

private suspend fun RoutingContext.startSignIn(auth: GitHubAuth) {
    val state = ByteArray(24).also(SecureRandom()::nextBytes).toHex()
    val returnTo =
        call.request.queryParameters["returnTo"]?.takeIf {
            it.startsWith("/") && !it.startsWith("//")
        } ?: "/"
    call.sessions.set(SignInState(state, returnTo))
    call.respondRedirect(auth.authorizeUrl(state))
}

private suspend fun RoutingContext.finishSignIn(auth: GitHubAuth) {
    val expected = call.sessions.get<SignInState>()
    call.sessions.clear<SignInState>()
    val code = call.request.queryParameters["code"]
    val state = call.request.queryParameters["state"]
    if (expected == null || code == null || state != expected.state) {
        call.respondText(
            "Sign-in failed. Go back to otoscope and try again.",
            status = HttpStatusCode.BadRequest,
        )
        return
    }
    call.sessions.set(auth.completeSignIn(code))
    call.respondRedirect(expected.returnTo)
}

/** Signs out this browser only. The tokens stay, so other browsers stay signed in. */
private suspend fun RoutingContext.signOut() {
    call.sessions.clear<SignIn>()
    call.respond(HttpStatusCode.NoContent)
}

private suspend fun RoutingContext.receiveWebhook(webhooks: WebhookHandler) {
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

/** Serves GET [path], answering with what [answer] returns as the signed-in user. */
private inline fun <reified T : Any> Route.read(
    path: String,
    auth: GitHubAuth,
    crossinline answer: suspend ApplicationCall.(UserTokens) -> T,
) =
    get(path) {
        call.respond(auth.asUser(call.sessions.get<SignIn>()) { call.answer(it) })
    }

/**
 * Serves GET [path] as a stream of Server-Sent Events from [messages], for a signed-in user. The
 * stream ends when the user's tokens do.
 */
private fun Route.watch(
    path: String,
    messages: (SignIn, lastEventId: String?) -> Flow<ServerSentEvent>,
) {
    val log = LoggerFactory.getLogger("otoscope")
    route(path, HttpMethod.Get) {
        authenticate(SIGNED_IN) {
            sse {
                heartbeat()
                val signIn = checkNotNull(call.principal<SignIn>())
                messages(signIn, call.request.header("Last-Event-ID"))
                    .catch { exception ->
                        if (exception is NotSignedIn) {
                            log.info("Ended a watch: {}", exception.message)
                        } else {
                            // The response has already started, so StatusPages can't log this.
                            log.error("Watch failed", exception)
                            throw exception
                        }
                    }
                    .collect { send(it) }
            }
        }
    }
}

fun defaultHttpClient() =
    HttpClient(CIO) {
        install(ClientContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }
