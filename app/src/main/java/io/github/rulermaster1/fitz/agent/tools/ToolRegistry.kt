package io.github.rulermaster1.fitz.agent.tools

import io.github.rulermaster1.fitz.agent.RunCtx
import io.github.rulermaster1.fitz.agent.Tool

/** Tool instances for one run (screen tools read the run's last observation for risk and Bead text). */
object ToolRegistry {
    fun forRun(rc: RunCtx): List<Tool> = listOf(
        // screen
        GetScreenTool(rc), ScreenshotTool(rc), TapTool(rc), LongPressTool(rc), TypeTextTool(rc), SwipeTool(rc),
        ScrollTool(rc), PressKeyTool(rc), OpenAppTool(rc), ListAppsTool(rc), OpenUrlTool(rc), WaitTool(rc), AppMapTool(rc),
        // phone
        SetTimerTool(), SetAlarmTool(), ClipboardGetTool(), ClipboardSetTool(), DeviceInfoTool(),
        // plan + user
        SetPlanTool(), UpdateTaskTool(), AskTool(rc), AskUserTool(rc), ConfirmTool(rc), HandToUserTool(rc),
        // memory
        RememberTool(rc), RecallTool(rc), ForgetTool(rc),
        // actions + applets
        SaveActionTool(rc), ListActionsTool(), RunActionTool(rc),
        MakeAppletTool(rc), UpdateAppletTool(rc), ShowAppletTool(rc), ListAppletsTool(),
        // dev
        WebSearchTool(), FetchPageTool(), HttpRequestTool(), RunJsTool(rc), RunPythonTool(rc), FilesTool(),
        StockQuoteTool(), StockHistoryTool(), NewsTool(),
        // meta
        ProposeTool(), ReportIssueTool(rc), FinishTool(rc),
    )

    /** Tools that talk to the user or change run structure: never run in parallel. */
    val SEQUENTIAL = setOf("ask", "ask_user", "confirm", "hand_to_user", "set_plan", "update_task", "finish", "propose", "remember", "forget", "save_action", "run_action", "make_applet", "update_applet", "wait", "report_issue")
}
