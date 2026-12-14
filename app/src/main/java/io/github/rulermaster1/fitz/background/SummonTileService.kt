package io.github.rulermaster1.fitz.background

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.rulermaster1.fitz.R
import io.github.rulermaster1.fitz.agent.AgentUiState
import io.github.rulermaster1.fitz.agent.RunSource
import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.ui.HubActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Quick-settings tile: "Fitz · Tap to ask", or the Bead text while a run is active. */
class SummonTileService : TileService() {
    private var job: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        job?.cancel()
        job = Graph.scope.launch(Dispatchers.Main) { Graph.engine.state.collect { update(it) } }
    }

    override fun onStopListening() {
        job?.cancel(); job = null
        super.onStopListening()
    }

    private fun update(s: AgentUiState) {
        val t = qsTile ?: return
        t.label = getString(R.string.app_name)
        t.subtitle = if (s.running) s.beadText else getString(R.string.tile_subtitle)
        t.state = if (s.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.icon = Icon.createWithResource(this, R.drawable.ic_stat_fitz)
        t.contentDescription = if (s.running) "Fitz: ${s.beadText}" else "Fitz, tap to ask"
        t.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, HubActivity::class.java)
            .setAction(HubActivity.ACTION_SUMMON)
            .putExtra(HubActivity.EXTRA_SOURCE, RunSource.TILE.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val launch = {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun { launch() } else launch()
    }
}
