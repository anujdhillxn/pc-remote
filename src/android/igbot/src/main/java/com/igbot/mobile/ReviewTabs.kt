package com.igbot.mobile

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ReviewTab(val kind: String, val label: String) {
    POSTS("threads", "Posts"),
    COMMENTS("comments", "Comments"),
    FOLLOWS("suggestions", "Follows"),
    STATS("stats", "Stats"),
    LIVE("live", "Live");

    companion object {
        val queueTabs: List<ReviewTab> = listOf(POSTS, COMMENTS, FOLLOWS)
        fun fromKind(kind: String?): ReviewTab? = values().firstOrNull { it.kind == kind }
    }
}

enum class StatsWindow(val key: String, val shortLabel: String, val label: String) {
    H24("24h", "24h", "Last 24 hours"),
    D7("7d", "7d", "Last 7 days"),
    D30("30d", "30d", "Last 30 days"),
    ALL("all", "All", "All time");

    companion object {
        fun fromKey(key: String?): StatsWindow = values().firstOrNull { it.key == key } ?: D7
    }
}

object ReviewTabs {
    val SCHEDULE_TASKS: List<Pair<String, String>> = listOf(
        "content" to "Find posts",
        "comments" to "Draft comments",
        "follows" to "Find accounts",
        "post" to "Post carousel",
        "postComments" to "Post comments",
    )

    val LIMITS: List<Pair<String, String>> = listOf(
        "content" to "Posts waiting",
        "comments" to "Comments waiting",
        "follows" to "Accounts waiting",
    )
    val AUTO: List<Pair<String, String>> = listOf("post" to "Auto post", "postComments" to "Auto comment")

    private val nextFmt = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())
    private val stampFmt = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())

    fun defaultTab(counts: Map<ReviewTab, Int>): ReviewTab =
        ReviewTab.queueTabs.firstOrNull { (counts[it] ?: 0) > 0 } ?: ReviewTab.POSTS

    fun nextTabWithItems(current: ReviewTab, counts: Map<ReviewTab, Int>): ReviewTab? {
        val tabs = ReviewTab.queueTabs
        val start = tabs.indexOf(current).takeIf { it >= 0 } ?: 0
        for (offset in 1 until tabs.size) {
            val candidate = tabs[(start + offset) % tabs.size]
            if ((counts[candidate] ?: 0) > 0) return candidate
        }
        return null
    }

    fun statusRank(status: String): Int = when (status) {
        "pending", "uncertain" -> 0
        "approved", "queued", "publishing" -> 1
        else -> 2
    }

    fun shouldShow(tab: ReviewTab, status: String, queuedFollow: Boolean, showDone: Boolean): Boolean {
        if (showDone) return true
        return status in listOf("pending", "uncertain") && !(tab == ReviewTab.FOLLOWS && queuedFollow)
    }

    fun mediaStreamPath(account: String, threadId: String, mediaId: String): String =
        "/review/${Api.segment(account)}/threads/${Api.segment(threadId)}/media/${Api.segment(mediaId)}"

    fun originLabel(origin: String): String = when (origin) {
        "similar" -> "Similar account"
        "feed" -> "Home feed"
        "reply" -> "Reply on own post"
        else -> origin.ifBlank { "Comment" }.replaceFirstChar { it.uppercase() }
    }

    fun shortUrl(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.substringBefore('?').replace(Regex("^https?://(www\\.)?"), "").trimEnd('/')
    }

    fun formatNextRun(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String {
        if (iso.isNullOrBlank()) return "Off"
        return runCatching { "Next ${nextFmt.format(Instant.parse(iso).atZone(zone))}" }.getOrDefault("")
    }

    fun formatTimestamp(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String {
        if (iso.isNullOrBlank()) return ""
        return runCatching { stampFmt.format(Instant.parse(iso).atZone(zone)) }.getOrDefault("")
    }

    fun approvalPercent(approved: Int, rejected: Int): Int? {
        val total = approved + rejected
        return if (total <= 0) null else Math.round((approved * 100.0) / total).toInt()
    }
}
