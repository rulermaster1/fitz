package io.github.rulermaster1.fitz.ui.hub

import io.github.rulermaster1.fitz.data.NotifyMode
import io.github.rulermaster1.fitz.data.Routine
import io.github.rulermaster1.fitz.data.RoutineInput
import io.github.rulermaster1.fitz.data.RunMode
import io.github.rulermaster1.fitz.data.Schedule
import io.github.rulermaster1.fitz.data.ScheduleType

/** The three starter Actions offered at the end of onboarding (F1.5). */
object Starters {
    val morningBrief = Routine(
        id = "starter_morning_brief",
        name = "Morning brief",
        emoji = "☀️",
        description = "Weather, headlines and markets in one short read",
        mode = RunMode.BACKGROUND,
        notifyMode = NotifyMode.ALWAYS,
        schedule = Schedule(type = ScheduleType.DAILY, hour = 7, minute = 30),
        inputs = listOf(
            RoutineInput("city", "City", "London"),
            RoutineInput("topics", "Topics", "world, technology, business"),
        ),
        instructions = """
            Prepare my morning brief for today. Use web and data tools only; do not open apps.

            1. Weather in {city}: today's high and low, chance of rain, and anything unusual (storms, heat, frost). One line.
            2. Headlines: the 5 most important stories from the last 12 hours across {topics}. Use the news tool, prefer reputable sources, skip duplicates. For each: a plain one-sentence summary and the source name.
            3. Markets: one line with the S&P 500, Nasdaq and the 10-year yield (direction and % change since the previous close).

            Format: a title line "Morning brief · <weekday>", then three short sections (Weather, Headlines, Markets). Keep the whole brief under 180 words. No filler, no greetings.
        """.trimIndent(),
    )

    val checkInbox = Routine(
        id = "starter_check_inbox",
        name = "Check inbox",
        emoji = "📬",
        description = "Reads unread mail and tells you what needs a reply",
        mode = RunMode.SCREEN,
        notifyMode = NotifyMode.ON_CHANGE,
        schedule = Schedule(type = ScheduleType.DAILY, hour = 9, minute = 0, graceMinutes = 120),
        inputs = listOf(RoutineInput("mailApp", "Mail app", "Gmail", options = listOf("Gmail", "Outlook", "Samsung Email"))),
        instructions = """
            Open {mailApp} and look at my unread email from the last 24 hours in the primary inbox.

            - Read subject lines and previews; open a message only when the preview is not enough to tell what it needs.
            - Group the results as: Needs a reply (who, what they want, by when), FYI (one line each), and Ignorable (count only: newsletters, promotions, notifications).
            - Never send, reply, archive, delete, label or mark anything as read or unread. This is read-only.
            - If {mailApp} asks me to sign in, hand it to me instead of typing a password.

            Finish with a summary that starts with the number of emails that need a reply.
        """.trimIndent(),
    )

    val portfolioCheck = Routine(
        id = "starter_portfolio_check",
        name = "Portfolio check",
        emoji = "📈",
        description = "End-of-day moves and news for your tickers",
        mode = RunMode.BACKGROUND,
        notifyMode = NotifyMode.ALWAYS,
        schedule = Schedule(type = ScheduleType.WEEKLY, hour = 16, minute = 15, daysOfWeek = listOf(1, 2, 3, 4, 5)),
        inputs = listOf(RoutineInput("tickers", "Tickers", "AAPL, MSFT, NVDA, VOO")),
        instructions = """
            Check how these holdings did today: {tickers}.

            1. Get a quote for each symbol: price, day change and % change, plus the day's high and low.
            2. Flag any symbol that moved more than 3 % either way and find the most likely reason with the news tool (last 2 days). One sentence each, with the source.
            3. Note anything scheduled soon that matters: earnings dates or dividends in the next 7 days, if the news mentions them.

            Format: a one-line overall verdict first ("Mostly up, NVDA leads +4.2 %"), then a compact table (symbol · price · % change), then the flagged notes.
            If this Action has a linked applet, push the data to it as JSON: {"asOf": <epoch ms>, "holdings": [{"symbol", "price", "change", "changePct"}], "notes": [string]}.
            Never place trades or open brokerage apps.
        """.trimIndent(),
    )

    val all = listOf(morningBrief, checkInbox, portfolioCheck)
}
