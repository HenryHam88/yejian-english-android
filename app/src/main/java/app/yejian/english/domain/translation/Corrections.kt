package app.yejian.english.domain.translation

import app.yejian.english.domain.article.Correction

/** Feedback IDs are generated per response. Match by text and category inside one versioned unit. */
fun List<Correction>.graded(key: DraftKey, source: String, draft: String, feedback: ValidatedCritique): List<Correction> {
    if (feedback.rejected > 0 && feedback.issues.isEmpty()) return this
    fun fingerprint(i: Issue) = i.sourceSpan to i.errorType
    val pending = feedback.issues.filter { !it.disputed && it.verdict == Verdict.SUBSTANTIVE_ERROR }
        .distinctBy(::fingerprint)
    val old = filter { it.key == key }
    val current = pending.map { issue ->
        val carry = old.any { fingerprint(it.issue) == fingerprint(issue) && it.retry }
        Correction(key, issue, source, draft, retry = carry)
    }
    val previous = old.filter { c -> pending.none { fingerprint(it) == fingerprint(c.issue) } }
        .map { if (feedback.rejected == 0) it.copy(fixed = true) else it }
    return current + previous + filterNot { it.key == key }
}
