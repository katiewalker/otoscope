package otoscope

import kotlinx.serialization.Serializable

/** Short-lived cookie holding the OAuth state between /auth/login and /auth/callback. */
@Serializable data class SignInState(val state: String, val returnTo: String)
