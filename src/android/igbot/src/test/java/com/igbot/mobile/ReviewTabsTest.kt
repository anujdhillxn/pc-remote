package com.igbot.mobile

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneOffset

class ReviewTabsTest {
    @Test fun defaultTabPicksFirstNonEmptyTab() {
        assertEquals(ReviewTab.POSTS, ReviewTabs.defaultTab(mapOf(ReviewTab.POSTS to 2, ReviewTab.COMMENTS to 5, ReviewTab.FOLLOWS to 1)))
        assertEquals(ReviewTab.COMMENTS, ReviewTabs.defaultTab(mapOf(ReviewTab.POSTS to 0, ReviewTab.COMMENTS to 3, ReviewTab.FOLLOWS to 1)))
        assertEquals(ReviewTab.FOLLOWS, ReviewTabs.defaultTab(mapOf(ReviewTab.POSTS to 0, ReviewTab.COMMENTS to 0, ReviewTab.FOLLOWS to 4)))
        assertEquals(ReviewTab.POSTS, ReviewTabs.defaultTab(emptyMap()))
    }

    @Test fun nextTabWithItemsWrapsAroundAndSkipsEmpty() {
        val counts = mapOf(ReviewTab.POSTS to 0, ReviewTab.COMMENTS to 2, ReviewTab.FOLLOWS to 1)
        assertEquals(ReviewTab.COMMENTS, ReviewTabs.nextTabWithItems(ReviewTab.POSTS, counts))
        assertEquals(ReviewTab.FOLLOWS, ReviewTabs.nextTabWithItems(ReviewTab.COMMENTS, counts))
        assertEquals(ReviewTab.COMMENTS, ReviewTabs.nextTabWithItems(ReviewTab.FOLLOWS, counts))
        assertNull(ReviewTabs.nextTabWithItems(ReviewTab.POSTS, mapOf(ReviewTab.POSTS to 3)))
    }

    @Test fun mediaStreamPathEncodesSegments() {
        assertEquals(
            "/review/cat%20acct/threads/t1/media/m1",
            ReviewTabs.mediaStreamPath("cat acct", "t1", "m1"),
        )
    }

    @Test fun originLabelsAreReadable() {
        assertEquals("Home feed", ReviewTabs.originLabel("feed"))
        assertEquals("Similar account", ReviewTabs.originLabel("similar"))
        assertEquals("Reply on own post", ReviewTabs.originLabel("reply"))
        assertEquals("Comment", ReviewTabs.originLabel(""))
    }

    @Test fun statusRankingAndShowDoneFiltering() {
        assertEquals(0, ReviewTabs.statusRank("pending"))
        assertEquals(0, ReviewTabs.statusRank("uncertain"))
        assertEquals(1, ReviewTabs.statusRank("approved"))
        assertEquals(1, ReviewTabs.statusRank("queued"))
        assertEquals(2, ReviewTabs.statusRank("published"))
        assertEquals(2, ReviewTabs.statusRank("rejected"))

        assertTrue(ReviewTabs.shouldShow(ReviewTab.POSTS, "pending", false, showDone = false))
        assertFalse(ReviewTabs.shouldShow(ReviewTab.POSTS, "approved", false, showDone = false))
        assertTrue(ReviewTabs.shouldShow(ReviewTab.POSTS, "approved", false, showDone = true))
        assertFalse(ReviewTabs.shouldShow(ReviewTab.FOLLOWS, "pending", queuedFollow = true, showDone = false))
        assertTrue(ReviewTabs.shouldShow(ReviewTab.FOLLOWS, "pending", queuedFollow = true, showDone = true))
    }

    @Test fun shortUrlAndTimeFormatting() {
        assertEquals("instagram.com/p/abc", ReviewTabs.shortUrl("https://www.instagram.com/p/abc/?igsh=123"))
        assertEquals("", ReviewTabs.shortUrl(""))
        assertEquals("Off", ReviewTabs.formatNextRun(null))
        assertTrue(ReviewTabs.formatNextRun("2026-12-19T14:30:00Z", ZoneOffset.UTC).contains("14:30"))
        assertTrue(ReviewTabs.formatTimestamp("2026-12-19T14:30:00Z", ZoneOffset.UTC).contains("14:30"))
    }

    @Test fun statsTabWindowsAndApprovalPercent() {
        assertEquals(ReviewTab.STATS, ReviewTab.fromKind("stats"))
        assertEquals(StatsWindow.H24, StatsWindow.fromKey("24h"))
        assertEquals(StatsWindow.D30, StatsWindow.fromKey("30d"))
        assertEquals(StatsWindow.ALL, StatsWindow.fromKey("all"))
        assertEquals(StatsWindow.D7, StatsWindow.fromKey("unknown"))
        assertNull(ReviewTabs.approvalPercent(0, 0))
        assertEquals(100, ReviewTabs.approvalPercent(5, 0))
        assertEquals(0, ReviewTabs.approvalPercent(0, 4))
        assertEquals(67, ReviewTabs.approvalPercent(2, 1))
    }
}
