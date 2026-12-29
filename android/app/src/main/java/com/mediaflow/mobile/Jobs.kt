package com.mediaflow.mobile

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as CJob
import kotlinx.coroutines.withContext

/** One download or conversion shown in the lists. */
class Job(val id: String, val kind: String, title: String) {
    var title by mutableStateOf(title)
    var status by mutableStateOf("Waiting…")
    var progress by mutableStateOf(-1f) // -1 = indeterminate
    var state by mutableStateOf(State.RUNNING)
    var thumb by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    val outputs = mutableStateListOf<Pair<Uri, String>>() // uri, file name
    var worker: CJob? = null
    var retry: (() -> Unit)? = null
    enum class State { RUNNING, DONE, FAILED, CANCELED }
}

object Jobs {
    val downloads = mutableStateListOf<Job>()
    val conversions = mutableStateListOf<Job>()
    val transcriptions = mutableStateListOf<Job>()

    suspend fun add(list: MutableList<Job>, j: Job) = withContext(Dispatchers.Main) { list.add(0, j) }

    fun running(): List<Job> = (downloads + conversions + transcriptions).filter { it.state == Job.State.RUNNING }

    /** Foreground notification follows the running jobs. */
    fun refreshNotification(ctx: Context) {
        val r = running()
        if (r.isEmpty()) { WorkService.stop(ctx); return }
        val first = r.first()
        val p = if (first.progress >= 0) (first.progress * 100).toInt() else -1
        WorkService.update(ctx, if (r.size > 1) "${r.size} tasks · ${first.title}" else "${first.status} · ${first.title}", p)
    }
}
