package io.github.rulermaster1.fitz.assist

import android.service.voice.VoiceInteractionService

/** Default digital assistant: "press and hold side key" → [FitzSessionService]. Holds no state while idle. */
class FitzVoiceInteractionService : VoiceInteractionService()
