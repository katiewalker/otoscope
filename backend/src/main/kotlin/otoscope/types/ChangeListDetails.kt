package otoscope.types

/** One CL: the user's facts about it, and its description as HTML. */
data class ChangeListDetails(val facts: ChangeListFacts, val descriptionHtml: String)
