package otoscope.types

import otoscope.api.model.Person

/** A GitHub account, as otoscope shows it. */
data class GitHubUser(val login: String, val name: String?, val avatarUrl: String) {
    fun toPerson() = Person(username = login, name = name, avatarUrl = avatarUrl)
}
