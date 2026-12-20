package com.klipzu.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.klipzu.app.R
import com.klipzu.app.data.DownloadItem
import com.klipzu.app.data.History
import com.klipzu.app.data.Status
import com.klipzu.app.ui.MainActivity
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Home screen widget: a one-tap "Paste link" button, a shortcut to Downloads, and the
 * progress of what's downloading now. It refreshes when downloads change (at most every few seconds).
 */
class KlipzuWidget : GlanceAppWidget() {
    companion object {
        private val BG = ColorProvider(Color(0xFF0B0D10))
        private val CARD = ColorProvider(Color(0xFF1A1E24))
        private val LIME = ColorProvider(Color(0xFFC6FF4A))
        private val INK = ColorProvider(Color(0xFF0B0D10))
        private val TEXT = ColorProvider(Color(0xFFF2F4F7))
        private val MUTED = ColorProvider(Color(0xFF9AA3AE))

        /** Redraws every Klipzu widget on the home screen. Safe to call often and from any thread. */
        suspend fun refresh(context: Context) {
            runCatching { KlipzuWidget().updateAll(context.applicationContext) }
        }
    }

    private class Snapshot(val active: List<DownloadItem>, val doneToday: Int)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        withTimeoutOrNull(3000) { History.awaitLoaded() }
        val items = History.items.value
        val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
        val snap = Snapshot(
            active = items.filter { it.isPending },
            doneToday = items.count { it.status == Status.DONE && it.updatedAt > dayAgo },
        )
        provideContent { Content(context, snap) }
    }

    @Composable
    private fun Content(context: Context, snap: Snapshot) {
        val paste = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PASTE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val downloads = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "downloads")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        Column(
            GlanceModifier.fillMaxSize().background(BG).cornerRadius(20.dp).padding(12.dp),
        ) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(context.getString(R.string.app_name), style = TextStyle(color = LIME, fontSize = 16.sp, fontWeight = FontWeight.Bold))
                Spacer(GlanceModifier.defaultWeight())
                val status = when {
                    snap.active.isNotEmpty() -> context.getString(R.string.widget_n_active, snap.active.size)
                    snap.doneToday > 0 -> context.getString(R.string.widget_n_done, snap.doneToday)
                    else -> ""
                }
                Text(status, style = TextStyle(color = MUTED, fontSize = 12.sp))
            }
            Spacer(GlanceModifier.height(8.dp))
            val current = snap.active.firstOrNull { it.status == Status.RUNNING } ?: snap.active.firstOrNull()
            if (current != null) {
                Column(GlanceModifier.fillMaxWidth().background(CARD).cornerRadius(12.dp).padding(10.dp).clickable(actionStartActivity(downloads))) {
                    Text(current.title.ifBlank { current.url }, maxLines = 1, style = TextStyle(color = TEXT, fontSize = 13.sp))
                    Spacer(GlanceModifier.height(6.dp))
                    if (current.status == Status.RUNNING && current.progress > 0f) {
                        LinearProgressIndicator(current.progress.coerceIn(0f, 1f), GlanceModifier.fillMaxWidth(), color = LIME, backgroundColor = BG)
                    } else {
                        Text(
                            context.getString(
                                when (current.status) {
                                    Status.PAUSED -> R.string.status_paused
                                    Status.QUEUED -> R.string.status_queued
                                    else -> R.string.stage_preparing
                                }
                            ),
                            style = TextStyle(color = MUTED, fontSize = 12.sp),
                        )
                    }
                }
                Spacer(GlanceModifier.height(8.dp))
            }
            Row(GlanceModifier.fillMaxWidth()) {
                Box(
                    GlanceModifier.defaultWeight().height(44.dp).background(LIME).cornerRadius(22.dp).clickable(actionStartActivity(paste)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(context.getString(R.string.paste_link), style = TextStyle(color = INK, fontSize = 14.sp, fontWeight = FontWeight.Bold))
                }
                Spacer(GlanceModifier.width(8.dp))
                Box(
                    GlanceModifier.defaultWeight().height(44.dp).background(CARD).cornerRadius(22.dp).clickable(actionStartActivity(downloads)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(context.getString(R.string.tab_downloads), style = TextStyle(color = TEXT, fontSize = 14.sp))
                }
            }
        }
    }
}

class KlipzuWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = KlipzuWidget()
}
